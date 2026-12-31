#!/usr/bin/env bash
# EK2 planted-case suite. Writes only under fixtures/ + results/.
set -uo pipefail
cd "$(dirname "$0")"; mkdir -p fixtures results
EA2=../lane-ea2-ct1-bundle
PRE=3dca6a412f289bae15468937eeec6c69396e4b78a4c9c814d9fa273ce62f0fe1
AV3=d5c6fdce3653d4266512fe35e682ea42da96d3a7dd8742ac2a528d303d38025a
CT1=9cf90779bb369f625c5aba38dfcd062deafcab09dfb837543518dc497d1c8b2b
TGT=app/src/main/java/com/dreamscape/dreamplay/compat2/FileDetect.java
# synthetic EA1 result: CT1 copy + comment (Marker preserved); hash computed, not pinned
cp "$EA2/files/FileDetect.java.ct1-patched" fixtures/FileDetect.java.ea1-synthetic
printf '\n// EA1 synthetic tail-fix placeholder for EK2 guard test only\n' >> fixtures/FileDetect.java.ea1-synthetic
EA1H=$(sha256sum fixtures/FileDetect.java.ea1-synthetic | cut -d' ' -f1)
# planted fixtures
sed 's/compat2\/FileDetect/core\/FileDetect/g' "$EA2/ct1-filedetect.patch" > fixtures/core-twin.patch
sed 's/, PATH_TRAVERSAL_ENTRY//' "$EA2/files/FileDetect.java.ct1-patched" > fixtures/marker-removed.java
grep "enum Marker" fixtures/marker-removed.java | grep -q PATH_TRAVERSAL_ENTRY && { echo "fixture build failed: marker still in enum"; exit 1; } || true
sed 's/ANTI_CHEAT, DRM/DRM, ANTI_CHEAT/' "$EA2/files/FileDetect.java.ct1-patched" > fixtures/marker-reordered.java
cat > fixtures/ExhaustiveSwitch.java <<'EOF'
class ExhaustiveSwitch { String f(FileDetect.Marker marker) {
  return switch (marker) {
    case ANTI_CHEAT -> "a"; case DRM -> "d"; case KERNEL_DRIVER -> "k";
    case NATIVE_64 -> "64"; case NATIVE_32 -> "32"; case PATH_TRAVERSAL_ENTRY -> "p";
  };
} }
EOF
sed 's/case PATH_TRAVERSAL_ENTRY -> "p";/case PATH_TRAVERSAL_ENTRY -> "p"; default -> "other";/' \
  fixtures/ExhaustiveSwitch.java > fixtures/SwitchWithDefault.java

python3 - "$PRE" "$AV3" "$CT1" "$EA1H" "$TGT" <<'PY'
import json,sys,pathlib
pre,av3,ct1,ea1h,tgt=sys.argv[1:6]; F=pathlib.Path("fixtures")
ea1={"id":"EA1","result_hash":ea1h,"result_file":"fixtures/FileDetect.java.ea1-synthetic"}
ct1s={"id":"CT1","patch_file":"../lane-ea2-ct1-bundle/ct1-filedetect.patch",
      "result_file":"../lane-ea2-ct1-bundle/files/FileDetect.java.ct1-patched"}
plans={
 "genuine-full":      {"target":tgt,"current_hash":pre,"steps":["AV3",ct1s,ea1]},
 "genuine-skip-av3":  {"target":"app/"+tgt,"current_hash":av3,"steps":[ct1s,ea1]},
 "ct1-alone-warn":    {"target":tgt,"current_hash":av3,"steps":[ct1s]},
 "wrong-order":       {"target":tgt,"current_hash":pre,"steps":["CT1","AV3"]},
 "wrong-order-ea1":   {"target":tgt,"current_hash":av3,"steps":[ea1,"CT1"]},
 "pre-av3-ct1":       {"target":tgt,"current_hash":pre,"steps":[ct1s]},
 "unknown-hash":      {"target":tgt,"current_hash":"0"*64,"steps":["AV3"]},
 "core-twin-target":  {"target":tgt.replace("compat2","core"),"current_hash":av3,"steps":[ct1s]},
 "core-twin-patch":   {"target":tgt,"current_hash":av3,"steps":[{"id":"CT1","patch_file":"fixtures/core-twin.patch"}]},
 "duplicate-ct1":     {"target":tgt,"current_hash":av3,"steps":["CT1","CT1"]},
 "ea1-without-ct1":   {"target":tgt,"current_hash":av3,"steps":[ea1]},
 "ea1-no-result-hash":{"target":tgt,"current_hash":ct1,"steps":[{"id":"EA1"}]},
 "ea1-hash-mismatch": {"target":tgt,"current_hash":ct1,"steps":[{"id":"EA1","result_hash":"1"*64,"result_file":"fixtures/FileDetect.java.ea1-synthetic"}]},
 "marker-removed":    {"target":tgt,"current_hash":av3,"steps":[ct1s,ea1],"marker_after_file":"fixtures/marker-removed.java"},
 "marker-reordered":  {"target":tgt,"current_hash":av3,"steps":[ct1s,ea1],"marker_after_file":"fixtures/marker-reordered.java"},
 "switch-exhaustive": {"target":tgt,"current_hash":av3,"steps":[ct1s,ea1],"marker_consumers":["fixtures/ExhaustiveSwitch.java"]},
 "switch-default-ok": {"target":tgt,"current_hash":av3,"steps":[ct1s,ea1],"marker_consumers":["fixtures/SwitchWithDefault.java"]},
}
for n,p in plans.items(): (F/f"{n}.json").write_text(json.dumps(p,indent=1))
print("plans",len(plans),"ea1-synthetic",ea1h)
PY

pass=0; failn=0
run(){ # name want_rc want_grep [extra args]
  local name=$1 want=$2 grep_s=$3; shift 3
  local out="results/$name${OUT_SUFFIX:-}.txt"
  python3 check_order.py "fixtures/$name.json" "$@" > "$out" 2>&1; local rc=$?
  if [ "$rc" = "$want" ] && grep -q "$grep_s" "$out"; then
    echo "PASS $name rc=$rc"; pass=$((pass+1))
  else echo "FAIL $name rc=$rc want=$want grep='$grep_s'"; sed 's/^/  /' "$out"; failn=$((failn+1)); fi
}
run genuine-full       0 "EK2 PASS"
run genuine-skip-av3   0 "EK2 PASS"
run ct1-alone-warn     0 "WARN CT1 alone leaves >4 MiB appended text unflagged"
OUT_SUFFIX=-require-ea1 run ct1-alone-warn 1 "require-ea1" --require-ea1
run wrong-order        1 "wrong merge order"
run wrong-order-ea1    1 "wrong merge order"
run pre-av3-ct1        1 "STOP: target is pre-AV3"
run unknown-hash       1 "not a known state"
run core-twin-target   1 "core/ twin"
run core-twin-patch    1 "core/ twin"
run duplicate-ct1      1 "duplicate step"
run ea1-without-ct1    1 "EA1 requires base CT1"
run ea1-no-result-hash 1 "EA1 must declare result_hash"
run ea1-hash-mismatch  1 "result_file hash"
run marker-removed     1 "Marker API break"
run marker-reordered   1 "Marker API break"
run switch-exhaustive  1 "exhaustive switch over Marker"
run switch-default-ok  0 "EK2 PASS"
echo "EK2 TESTS: $pass passed, $failn failed" | tee results/summary.txt
[ "$failn" = 0 ]
