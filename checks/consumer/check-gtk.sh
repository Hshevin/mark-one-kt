#!/bin/sh
# Compile two independent C consumers. Pass an x86_64 Linux sysroot to cross-compile with Clang.
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
# Only the public headers should be needed, even without the rest of the checkout.
cp -R "$here/../../include" "$temp/include"
cp "$here/gtk/host.c" "$here/gtk/atspi.c" "$temp/"

compile() {
    source=$1
    shift
    "$compiler" -std=gnu11 -Wall -Wextra -Werror -I"$temp/include" "$@" \
        -c "$temp/$source.c" -o "$temp/$source.o"
}

if [ -n "${1:-}" ]; then
    compiler=${CC:-clang}
    sysroot=$1
    inc=$sysroot/usr/include
    lib=$sysroot/usr/lib/x86_64-linux-gnu
    set -- --target=x86_64-linux-gnu "--sysroot=$sysroot" -I"$inc/glib-2.0" -I"$lib/glib-2.0/include"
    compile host "$@" -I"$inc/gtk-3.0" -I"$inc/cairo" -I"$inc/pango-1.0" \
        -I"$inc/harfbuzz" -I"$inc/gdk-pixbuf-2.0" -I"$inc/atk-1.0"
    compile atspi "$@" -I"$inc/at-spi-2.0" -I"$inc/dbus-1.0" -I"$lib/dbus-1.0/include"
else
    compiler=${CC:-cc}
    gtk=$(pkg-config --cflags gtk+-3.0)
    compile host $gtk
    atspi=$(pkg-config --cflags atspi-2 gobject-2.0)
    compile atspi $atspi
fi
echo "GTK host and AT-SPI client compiled independently"
