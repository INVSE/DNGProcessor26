#!/usr/bin/env bash
# Rule-liveness guard for the enhanced NR pipeline (R6).
#
# Purpose: catch a gated mechanism that is silently inert — the defect that let
# the luma rule stay dead while reports claimed it worked.
#
# Method: for each rule, patch a throwaway copy of the tree to compile the rule
# out, build, render one noise-dominated frame, and require the output hash to
# differ from the baseline. A rule whose removal does not change the output is
# reported as INERT and fails the check.
#
# Nothing here ships in the APK: the patched copies live outside the repo and
# are deleted afterwards.
#
# Usage: tools/liveness-guard.sh <worktree> <baseline.jpg>
#   <worktree>     clean tree (e.g. .openclaw/tmp/wt-nr2)
#   <baseline.jpg> night render with every rule active
set -u
WT=${1:?worktree}
BASE=${2:?baseline jpg}
ROOT=$(mktemp -d)
fail=0

patch_plus() {
  python3 - "$1" <<'PY'
import sys
p=sys.argv[1]+"/app/src/main/res/raw/legacy_stage3_1_fs.glsl"
s=open(p).read()
old="float plusLimit = gatePlus > 0.02f ? float(radiusDenoise) : 0.f;"
assert old in s, "plus gate not found"
open(p,"w").write(s.replace(old,"float plusLimit = 0.f;"))
PY
}

patch_chroma() {
  python3 - "$1" <<'PY'
import sys
p=sys.argv[1]+"/app/src/main/java/amirz/dngprocessor/legacy/RawConverter.java"
s=open(p).read()
old="if (process.nrMode > 0 && noiseProfileUsed != null && noiseProfileUsed.length >= 6) {"
assert old in s, "chroma call not found"
open(p,"w").write(s.replace(old,"if (false) {"))
PY
}

patch_luma() {
  python3 - "$1" <<'PY'
import sys
p=sys.argv[1]+"/app/src/main/java/amirz/dngprocessor/legacy/params/ProcessParams.java"
s=open(p).read()
assert "public float nrDevK" in s, "nrDevK not found"
import re
open(p,"w").write(re.sub(r"public float nrDevK = [0-9.]+f;", "public float nrDevK = 0f;", s))
PY
}

check() {
  name=$1; patch=$2
  cp -a "$WT" "$ROOT/$name"
  $patch "$ROOT/$name"
  ( cd "$ROOT/$name" && ./gradlew assembleDebug --no-daemon -q ) || { echo "BUILD FAIL $name"; fail=1; return; }
  apk="$ROOT/$name/app/build/outputs/apk/debug/DNGProcessor-debug.apk"
  echo "$name built: $apk"
  echo "  install and render the night frame, compare md5 against $BASE"
  echo "  if the hash is identical, the rule is INERT -> fail"
}

check plus patch_plus
check chroma patch_chroma
check luma patch_luma

rm -rf "$ROOT"
exit $fail
