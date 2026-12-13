package com.opencode.ai.linux

import android.content.Context
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Встроенный Linux (Ubuntu 24.04, glibc) без root: образ скачивается на телефон, команды выполняет proot.
 * Нужен именно glibc-дистрибутив: официальный Antigravity CLI (agy) и большинство готовых программ
 * на musl (Alpine) не запускаются.
 * Агент и пользователь запускают программы внутри него: `sh "$YOUCODE_LINUX" 'команда'`.
 *
 * proot, его загрузчик и libtalloc лежат в jniLibs (engine/build-linux.sh), потому что Android
 * разрешает запускать файлы только из папки библиотек приложения.
 */
class LinuxManager(context: Context) {

    private val appContext = context.applicationContext
    private val libDir = File(appContext.applicationInfo.nativeLibraryDir)
    private val base = File(appContext.filesDir, "linux")

    val rootfs = File(base, "ubuntu")
    /** Скрипт-обёртка: `sh <script> 'команда'` выполняет команду внутри Linux. */
    val script = File(base, "run.sh")
    private val extraLibs = File(base, "lib")
    private val prootTmp = File(appContext.cacheDir, "proot")

    /** В APK есть proot (сборка с engine/build-linux.sh). */
    val available: Boolean
        get() = File(libDir, "libproot.so").exists() && File(libDir, "libproot-loader.so").exists()

    val installed: Boolean get() = File(rootfs, "usr/bin/bash").exists()

    /** Размер установленного Linux, МБ (для экрана). */
    fun sizeMb(): Long = if (!rootfs.exists()) 0 else rootfs.walkTopDown().sumOf { if (it.isFile) it.length() else 0L } / (1024 * 1024)

    /** Создаёт скрипт запуска (безопасно вызывать много раз, в том числе до установки). */
    fun writeScript() {
        base.mkdirs()
        prepareLibs()
        script.writeText(
            """
            |#!/system/bin/sh
            |# Запуск команды внутри встроенного Linux (Ubuntu) через proot.
            |# Использование: sh "${'$'}YOUCODE_LINUX" 'команда'
            |ROOT="${rootfs.absolutePath}"
            |LIB="${libDir.absolutePath}"
            |if [ ! -e "${'$'}ROOT/usr/bin/bash" ]; then
            |  echo "Linux не установлен. Открой меню → Linux и нажми «Установить»." >&2
            |  exit 127
            |fi
            |if [ ! -e "${'$'}LIB/libproot.so" ]; then
            |  echo "В этой сборке нет proot, Linux недоступен." >&2
            |  exit 127
            |fi
            |export PROOT_LOADER="${'$'}LIB/libproot-loader.so"
            |export PROOT_TMP_DIR="${prootTmp.absolutePath}"
            |export LD_LIBRARY_PATH="${extraLibs.absolutePath}:${'$'}LIB"
            |export PROOT_NO_SECCOMP=1
            |mkdir -p "${'$'}PROOT_TMP_DIR"
            |exec "${'$'}LIB/libproot.so" --rootfs="${'$'}ROOT" -0 --link2symlink --kill-on-exit \
            |  -b /dev -b /proc -b /sys -b "${'$'}PWD:/work" -w /work \
            |  /usr/bin/env -i HOME=/root TERM=xterm-256color LANG=C.UTF-8 \
            |  PATH=/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
            |  DEBIAN_FRONTEND=noninteractive \
            |  GIT_AUTHOR_NAME=YouCode-bot GIT_AUTHOR_EMAIL=bot@youcode.app \
            |  GIT_COMMITTER_NAME=YouCode-bot GIT_COMMITTER_EMAIL=bot@youcode.app \
            |  /bin/bash -c "${'$'}*"
            |""".trimMargin()
        )
        script.setReadable(true, false)
    }

    /** proot ищет libtalloc.so.2, а в jniLibs файл называется libtalloc.so: даём ему нужное имя симлинком. */
    private fun prepareLibs() {
        extraLibs.mkdirs()
        val link = File(extraLibs, "libtalloc.so.2")
        val target = File(libDir, "libtalloc.so")
        if (target.exists() && !link.exists()) {
            runCatching { Os.symlink(target.absolutePath, link.absolutePath) }
        }
    }

    /** Скачивает Ubuntu Base (arm64) и распаковывает. [onProgress] получает короткие подписи этапов. */
    suspend fun install(onProgress: (String) -> Unit): String = withContext(Dispatchers.IO) {
        check(available) { "В этой сборке нет proot, Linux недоступен." }
        base.mkdirs()

        onProgress("Ищу свежий образ Ubuntu…")
        val mirror = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release"
        val sums = httpText("$mirror/SHA256SUMS")
        val fileName = Regex("""(ubuntu-base-24\.04(?:\.\d+)?-base-arm64\.tar\.gz)""").find(sums)?.groupValues?.get(1)
            ?: error("Не нашёл образ Ubuntu Base в списке релизов.")

        val archive = File(appContext.cacheDir, fileName)
        download("$mirror/$fileName", archive) { done, total ->
            val mb = done / (1024 * 1024)
            onProgress(if (total > 0) "Скачиваю Ubuntu: $mb из ${total / (1024 * 1024)} МБ" else "Скачиваю Ubuntu: $mb МБ")
        }

        onProgress("Распаковываю…")
        rootfs.deleteRecursively()
        rootfs.mkdirs()
        val tar = ProcessBuilder("/system/bin/tar", "-xzf", archive.absolutePath, "-C", rootfs.absolutePath)
            .redirectErrorStream(true)
            .start()
        val tarOutput = tar.inputStream.bufferedReader().use { it.readText() }
        val finished = tar.waitFor(300, TimeUnit.SECONDS)
        if (!finished) { tar.destroyForcibly(); error("Распаковка заняла слишком много времени.") }
        archive.delete()
        check(installed) { "Не удалось распаковать образ: ${tarOutput.takeLast(300)}" }

        for (d in listOf("tmp", "root", "proc", "sys", "dev", "work")) File(rootfs, d).mkdirs()
        File(rootfs, "tmp").setWritable(true, false)
        File(rootfs, "etc/resolv.conf").apply {
            parentFile?.mkdirs()
            delete()
            writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        }
        // apt под proot: без отдельного пользователя _apt (смена uid/gid там не работает).
        File(rootfs, "etc/apt/apt.conf.d/99youcode").apply {
            parentFile?.mkdirs()
            writeText("APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\n")
        }
        File(rootfs, "etc/dpkg/dpkg.cfg.d/99youcode").apply {
            parentFile?.mkdirs()
            writeText("force-unsafe-io\n")
        }
        writeScript()
        writeRootfsHelpers()

        onProgress("Проверяю запуск…")
        run("head -n 2 /etc/os-release; uname -m", 90)
    }

    // ───────────────────────── Antigravity CLI ─────────────────────────

    /** Antigravity CLI (`agy`) установлен в Linux. */
    val antigravityInstalled: Boolean get() = File(rootfs, "root/.local/bin/agy").exists()

    /** Помощник внутри Linux: `agy-run "задача"` запускает Antigravity без интерфейса и печатает ответ. */
    private fun writeRootfsHelpers() {
        val bin = File(rootfs, "usr/local/bin").apply { mkdirs() }
        File(bin, "agy-run").apply {
            writeText(
                """
                |#!/bin/bash
                |# Antigravity CLI без интерфейса. agy -p без терминала молча не печатает ответ,
                |# поэтому запускаем под псевдотерминалом (script) и чистим вывод.
                |export PATH="/root/.local/bin:${'$'}PATH"
                |if ! command -v agy >/dev/null 2>&1; then
                |  echo "Antigravity CLI не установлен. Открой меню → Linux и нажми «Установить Antigravity»." >&2
                |  exit 127
                |fi
                |[ ${'$'}# -ge 1 ] || { echo "Использование: agy-run \"задача\"" >&2; exit 2; }
                |export AGY_PROMPT="${'$'}*"
                |timeout "${'$'}{AGY_TIMEOUT:-900}" script -qec 'agy --dangerously-skip-permissions -p "${'$'}AGY_PROMPT"' /dev/null \
                |  | sed -u -e 's/\r${'$'}//' -e 's/\x1b\[[0-9;?]*[a-zA-Z]//g'
                |exit ${'$'}{PIPESTATUS[0]}
                |""".trimMargin()
            )
            setExecutable(true, false)
            setReadable(true, false)
        }
    }

    /**
     * Ставит официальный Antigravity CLI командой из документации Google:
     * curl -fsSL https://antigravity.google/cli/install.sh | bash
     * (перед этим в чистой Ubuntu нужны curl и сертификаты). Строки вывода идут в [onLine].
     */
    suspend fun installAntigravity(onLine: (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        check(installed) { "Сначала установи Linux." }
        writeRootfsHelpers()
        val code = stream(
            "apt-get update && " +
                "apt-get install -y --no-install-recommends curl ca-certificates util-linux coreutils sed && " +
                "curl -fsSL https://antigravity.google/cli/install.sh | bash",
            timeoutSec = 1200, onLine = onLine
        )
        antigravityInstalled && code == 0
    }

    /**
     * Первый вход в Google для Antigravity: запускает agy, ловит ссылку входа в выводе и открывает её в браузере.
     * Возврат на localhost (loopback) обрабатывает сам agy: сеть у proot общая с телефоном.
     */
    suspend fun signInAntigravity(onLine: (String) -> Unit): Int = withContext(Dispatchers.IO) {
        check(antigravityInstalled) { "Сначала установи Antigravity CLI." }
        var opened = false
        stream("agy-run 'Ответь одним словом: готово'", timeoutSec = 300) { line ->
            onLine(line)
            if (!opened) {
                Regex("""https://\S*(accounts\.google\.com|oauth)\S*""").find(line)?.let { m ->
                    opened = true
                    openUrl(m.value.trimEnd('.', ',', ')'))
                }
            }
        }
    }

    private fun openUrl(url: String) {
        runCatching {
            appContext.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** Выполняет команду внутри Linux и возвращает вывод (stdout+stderr). Блокирующий вызов. */
    fun run(command: String, timeoutSec: Long = 60): String {
        val out = StringBuilder()
        stream(command, timeoutSec) { out.appendLine(it) }
        return out.toString().trim()
    }

    /** Строки вывода команды приходят в [onLine] по мере появления; возвращает код выхода (-1 при таймауте). */
    fun stream(command: String, timeoutSec: Long, workDir: File? = null, onLine: (String) -> Unit): Int {
        writeScript()
        val process = ProcessBuilder("/system/bin/sh", script.absolutePath, command)
            .directory(workDir?.takeIf { it.isDirectory } ?: appContext.filesDir)
            .redirectErrorStream(true)
            .start()
        val readerThread = Thread {
            process.inputStream.bufferedReader().useLines { lines -> lines.forEach { onLine(it) } }
        }
        readerThread.start()
        val done = process.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!done) {
            process.destroyForcibly()
            onLine("(остановлено по таймауту $timeoutSec с)")
        }
        readerThread.join(2000)
        return if (done) process.exitValue() else -1
    }

    /** Живой сеанс программы в Linux: читаем вывод кусками, пишем ввод (например, код авторизации). */
    class InteractiveSession internal constructor(private val process: Process) {
        val alive: Boolean get() = process.isAlive
        fun send(line: String) {
            runCatching { process.outputStream.apply { write((line + "\n").toByteArray(Charsets.UTF_8)); flush() } }
        }
        fun close() { process.destroyForcibly() }
    }

    /** Запускает [command] в Linux и отдаёт очищенный от управляющих последовательностей вывод в [onText]. */
    fun startInteractive(command: String, onText: (String) -> Unit, onExit: () -> Unit): InteractiveSession {
        writeScript()
        val process = ProcessBuilder("/system/bin/sh", script.absolutePath, command)
            .directory(appContext.filesDir)
            .redirectErrorStream(true)
            .start()
        Thread {
            val buf = ByteArray(4096)
            val ansi = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B\\][^\u0007]*\u0007|\u001B[()][A-Za-z0-9]")
            runCatching {
                while (true) {
                    val n = process.inputStream.read(buf)
                    if (n < 0) break
                    val text = String(buf, 0, n, Charsets.UTF_8).replace(ansi, "").replace("\r\n", "\n").replace("\r", "")
                    if (text.isNotEmpty()) onText(text)
                }
            }
            onExit()
        }.start()
        return InteractiveSession(process)
    }

    /** Удаляет установленный Linux (образ и все его файлы). */
    suspend fun uninstall() = withContext(Dispatchers.IO) {
        rootfs.deleteRecursively()
    }

    private fun httpText(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 30000
        try {
            check(c.responseCode in 200..299) { "HTTP ${c.responseCode} при загрузке $url" }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private suspend fun download(url: String, target: File, onBytes: (Long, Long) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 30000
        try {
            check(c.responseCode in 200..299) { "HTTP ${c.responseCode} при загрузке образа" }
            val total = c.contentLengthLong
            var done = 0L
            var lastReport = 0L
            c.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - lastReport >= 512 * 1024) {
                            lastReport = done
                            onBytes(done, total)
                        }
                    }
                }
            }
            onBytes(done, total)
        } finally {
            c.disconnect()
        }
    }
}
