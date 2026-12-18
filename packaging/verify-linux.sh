#!/bin/bash
# Checks and measures target/linux in a container with no Java and no network. After the Linux build, and after
# packaging/verify.py has recorded target/expected.json, from the project folder:
#   docker run --rm --network none -v "$PWD:/w:ro" python:3.13-slim bash /w/packaging/verify-linux.sh
cp -r /w/target/linux /opt/l && chmod -R a+rx /opt/l && cd /w || exit 1
which java || echo "no java"
export LC_ALL=C.UTF-8
for x in /opt/l/semantic /opt/l/semantic-jvm/bin/semantic; do
  echo "== $x"
  python3 packaging/verify.py compare target/expected.json "$x"
  timeout 60 python3 packaging/shell_linux.py "$x"
  python3 packaging/verify.py measure 200000 "$x"
done
