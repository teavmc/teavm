#!/bin/sh
# The CLI's shadow jar keeps only the first META-INF/services/org.teavm.vm.spi.TeaVMPlugin it meets, so TeaVM
# starts without the platform, JSO and metaprogramming plugins and fails ("Service not registered").
# Writes a copy of the jar with the four modules' registrations merged.
# usage: fixjar.sh <teavm repo> <cli-all.jar> <fixed copy>
set -e
repo=$1
src=$2
dst=$3
work=$(mktemp -d)
mkdir -p "$work/META-INF/services"
for module in classlib jso/impl metaprogramming/impl platform; do
    cat "$repo/$module/src/main/resources/META-INF/services/org.teavm.vm.spi.TeaVMPlugin"
    echo
done | grep -v '^\s*$' > "$work/META-INF/services/org.teavm.vm.spi.TeaVMPlugin"
cp "$src" "$dst"
(cd "$work" && jar uf "$dst" META-INF/services/org.teavm.vm.spi.TeaVMPlugin)
rm -rf "$work"
