#!/usr/bin/env bash
# Build the Git commands used by the IDE, without external transport helpers.
set -euo pipefail
cd "$(dirname "$0")"
ndk="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"
export PATH="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"
abi=${1:-arm64-v8a}
case "$abi" in
  arm64-v8a) arch=aarch64 ;;
  x86_64) arch=x86_64 ;;
  *) exit 2 ;;
esac
mkdir -p "build/native/$abi"
cd build/native
version=2.56.1
archive="git-$version.tar.xz"
if [[ ! -f $archive ]]; then
  curl -fsSL --retry 2 "https://mirrors.edge.kernel.org/pub/software/scm/git/$archive" -o "$archive"
fi
echo "f0b0bf89264b9bd2e1c640363e7529643989da76281600473c50745cd34a607f  $archive" | sha256sum -c -
if [[ ! -e $abi/Makefile ]]; then tar -xJf "$archive" -C "$abi" --strip-components=1; fi
cd "$abi"
make -j3 git CC="$arch-linux-android29-clang" AR=llvm-ar \
  CFLAGS="-Os -fPIE -ffunction-sections -fdata-sections" \
  LDFLAGS="-pie -Wl,--gc-sections,-z,max-page-size=16384" \
  NO_OPENSSL=1 NO_CURL=1 NO_EXPAT=1 NO_GETTEXT=1 NO_ICONV=1 NO_REGEX=1 \
  NO_RUST=1 NO_PTHREADS=1 NO_UNIX_SOCKETS=1 NO_PERL=1 NO_TCLTK=1 NO_PYTHON=1 NO_STRLCPY= \
  HAVE_SYNC_FILE_RANGE= PTHREAD_LIBS= SHELL=/bin/sh SHELL_PATH=/bin/sh RUNTIME_PREFIX=1
llvm-strip -o libgit.so git
