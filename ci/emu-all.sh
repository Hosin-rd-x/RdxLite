#!/bin/bash
# Runs ci/emu.sh for every self-test APK the apk job produced (full and/or mini).
set -u
rc=0
for f in out-test/selftest-*-x86_64.apk; do
  k=$(basename $f | sed 's/^selftest-//; s/-x86_64.apk$//')
  case $k in
    rdx) pkg=com.rdx.lite; p=full-rdx ;;
    reyhaneh) pkg=com.rdx.reyhaneh; p=full-rey ;;
    rdxmini) pkg=com.rdx.lite.mini; p=mini-rdx ;;
    reyhanehmini) pkg=com.rdx.reyhaneh.mini; p=mini-rey ;;
    *) continue ;;
  esac
  bash ci/emu.sh "$f" $pkg $p || rc=1
done
exit $rc
