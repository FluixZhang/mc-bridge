#!/usr/bin/env bash
# Exercise exact tuple/digest admission in isolated build directories. Requires
# two already prepared official named runtimes (accepted first, rejected second).
set -euo pipefail
if [[ $# != 2 ]]; then echo "usage: $0 ACCEPTED_RUNTIME REJECTED_RUNTIME" >&2; exit 2; fi
accepted=$(realpath "$1"); rejected=$(realpath "$2")
root=$(cd "$(dirname "$0")/../.." && pwd)
scratch=$(mktemp -d); trap 'rm -rf -- "$scratch"' EXIT
cat >"$scratch/gate-test.gradle" <<'GRADLE'
allprojects { p ->
    if (p.name == 'bridge-forge-runtime') p.afterEvaluate {
        p.layout.buildDirectory.set(p.file(p.property('gateTestOutput')))
        if (p.hasProperty('gateTestChangedBytes')) {
            p.tasks.jar.from(p.rootProject.file('bridge-forge-modern/tests/release_gate.sh')) {
                into 'META-INF/test-only'
            }
        }
    }
}
GRADLE
gradle() {
    local runtime=$1 output=$2 task=$3; shift 3
    "${GRADLE:-$root/gradlew}" -p "$root" --configure-on-demand --offline -I "$scratch/gate-test.gradle" \
        "-PforgeRuntime=$runtime" "-PgateTestOutput=$output" "$@" ":bridge-forge-runtime:$task"
}
reject() {
    local runtime=$1 output=$2; shift 2
    if gradle "$runtime" "$output" releaseManifest "$@" >"$scratch/rejected.log" 2>&1; then
        echo 'unexpected release manifest' >&2; exit 1
    fi
    grep -q 'No accepted live evidence' "$scratch/rejected.log" || { cat "$scratch/rejected.log" >&2; exit 1; }
    test ! -e "$output/libs/manifest.json"
}
gradle "$accepted" "$scratch/a" releaseManifest
test -s "$scratch/a/libs/manifest.json"
# Same tuple, changed artifact: never leave the preceding valid manifest.
reject "$accepted" "$scratch/a" -PgateTestChangedBytes
# Rebuilding only a candidate cannot retain stale metadata even when up-to-date.
gradle "$rejected" "$scratch/r" jar
test -f "$(find "$scratch/r/libs" -name '*.jar' -print -quit)"
printf '{}\n' >"$scratch/r/libs/manifest.json"
gradle "$rejected" "$scratch/r" jar
test ! -e "$scratch/r/libs/manifest.json"
printf '{}\n' >"$scratch/r/libs/manifest.json"
reject "$rejected" "$scratch/r"
# Even upstream validation failures on an identifiable exact runtime invalidate metadata.
mkdir "$scratch/broken"
cp "$accepted"/forge-*-shim.jar "$scratch/broken/"
printf '{}\n' >"$scratch/a/libs/manifest.json"
if gradle "$scratch/broken" "$scratch/a" releaseManifest >"$scratch/incomplete.log" 2>&1; then
    echo 'unexpected acceptance for missing runtime libraries' >&2; exit 1
fi
grep -q 'Missing declared Forge library' "$scratch/incomplete.log" || { cat "$scratch/incomplete.log" >&2; exit 1; }
test ! -e "$scratch/a/libs/manifest.json"
echo 'Forge live release gate passed (approved, drift, rejected, stale, incomplete).'
