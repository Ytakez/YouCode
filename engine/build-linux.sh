#!/bin/sh
# Встроенный Linux YouCode: берём готовый proot для Android из репозитория Termux и кладём в jniLibs.
# Результат (arm64): libproot.so, libproot-loader.so, libtalloc.so — запускаются только из папки библиотек Android.
# Сам дистрибутив (Alpine) скачивается уже на телефоне по кнопке «Установить» в приложении.
set -eu

ROOT=$(cd "$(dirname "$0")" && pwd)
WORK="$ROOT/.work-linux"
TARGET_DIR="$ROOT/../app/src/main/jniLibs/arm64-v8a"
REPO="https://packages.termux.dev/apt/termux-main"
INDEX="$REPO/dists/stable/main/binary-aarch64/Packages"

log() { printf '==> %s\n' "$*"; }

mkdir -p "$WORK" "$TARGET_DIR"
cd "$WORK"

log "Читаю индекс пакетов Termux"
curl -fsSL -o Packages "$INDEX"

# Путь к .deb последней версии пакета из индекса
deb_path() {
    awk -v pkg="$1" '
        /^Package: / { p = ($2 == pkg) }
        p && /^Filename: / { print $2 }
    ' Packages | tail -n 1
}

fetch_deb() {
    name="$1"
    rel=$(deb_path "$name")
    [ -n "$rel" ] || { echo "Пакет $name не найден в индексе Termux" >&2; exit 1; }
    log "Скачиваю $name ($rel)"
    curl -fsSL -o "$name.deb" "$REPO/$rel"
    rm -rf "x-$name" && mkdir "x-$name"
    (cd "x-$name" && ar x "../$name.deb" && tar -xf data.tar.* )
}

fetch_deb proot
fetch_deb libtalloc
fetch_deb libandroid-shmem

PREFIX_DIR="data/data/com.termux/files/usr"
cp "x-proot/$PREFIX_DIR/bin/proot" "$TARGET_DIR/libproot.so"
cp "x-proot/$PREFIX_DIR/libexec/proot/loader" "$TARGET_DIR/libproot-loader.so"

# libtalloc: proot ждёт libtalloc.so.2, а Android пакует только lib*.so. Кладём как libtalloc.so,
# а приложение при запуске делает симлинк libtalloc.so.2 (см. LinuxManager.prepareLibs).
TALLOC=$(ls x-libtalloc/$PREFIX_DIR/lib/libtalloc.so.* 2>/dev/null | head -n 1)
[ -n "$TALLOC" ] || { echo "libtalloc не найден в пакете" >&2; exit 1; }
cp "$TALLOC" "$TARGET_DIR/libtalloc.so"

# libandroid-shmem: proot из Termux требует её (без неё: «library libandroid-shmem.so not found»).
cp "x-libandroid-shmem/$PREFIX_DIR/lib/libandroid-shmem.so" "$TARGET_DIR/libandroid-shmem.so"
chmod 755 "$TARGET_DIR/libproot.so" "$TARGET_DIR/libproot-loader.so"

# Проверяем, что все зависимости proot учтены, иначе на телефоне будет CANNOT LINK EXECUTABLE.
log "Зависимости proot:"
NEEDED=$(readelf -d "$TARGET_DIR/libproot.so" | sed -n 's/.*Shared library: \[\(.*\)\]/\1/p')
echo "$NEEDED"
MISSING=""
for lib in $NEEDED; do
    case "$lib" in
        libc.so|libm.so|libdl.so|liblog.so|libz.so|libtalloc.so.2|libandroid-shmem.so) ;;
        *) MISSING="$MISSING $lib" ;;
    esac
done
if [ -n "$MISSING" ]; then
    echo "Для proot нужны ещё библиотеки:$MISSING (добавь их пакет в fetch_deb)" >&2
    exit 1
fi

log "Готово:"
ls -la "$TARGET_DIR"/libproot.so "$TARGET_DIR"/libproot-loader.so "$TARGET_DIR"/libtalloc.so "$TARGET_DIR"/libandroid-shmem.so
