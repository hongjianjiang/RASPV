#!/usr/bin/env bash
# Build the artifact to deposit on Zenodo and submit to the CAV 2027 artifact evaluation:
#
#   IMAGE=raspv:cav27 DOI=10.5281/zenodo.NNNNNNN bash artifact/make_archive.sh [OUT_DIR]
#
# OUT_DIR (default ./zenodo) then holds raspv-cav27-artifact.zip, the file to upload, and the
# files in it:
#   raspv-source.tar.gz  the repository at the last commit, with the sources of its submodules
#                        (abc, kind2, aaltaf) and the datasets that git does not track (FLaRe,
#                        Classic, Expressivity and Subregular, and the 44 random languages; checked
#                        against their manifests), without old patches, and with ~ for the authors'
#                        home folders in the recorded results
#   raspv-image.tar.gz   the Docker image IMAGE, built from exactly these sources (docker save)
#   reference-output/    the smoke test, the unit tests and steps 1 and 2 of README.md, run in that image
#   README.md            artifact/ZENODO.md with the commit, the DOI, the image size and the
#                        time of the smoke test filled in
#   LICENSE.txt          LICENSE
#   SHA256SUMS           checksums of the files above
# and prints the SHA-256 of the zip, which the artifact submission asks for.
#
# Variables:
#   IMAGE    tag of the image to build and save (without it: only the source archive and README)
#   DOI      the DOI that Zenodo reserved for this version (Zenodo: New upload > Reserve DOI)
#   SOURCE   head (default): the last commit, which must have no uncommitted changes;
#            worktree: the working tree as it is, untracked files included (for a test run)
#   NOBUILD  1: save the existing image IMAGE instead of building it (it must come from the
#            same sources)
#
# Building the image takes about 45 minutes the first time, mostly compiling Z3 and ABC; with
# Docker's cache, a rebuild after a change to the sources takes about 5 minutes. The steps after
# it (smoke test, unit tests, steps 1 and 2, docker save) take about 20 minutes.
set -euo pipefail
cd "$(dirname "$0")/.."
REPO=$(pwd)
OUT=$(mkdir -p "${1:-zenodo}" && cd "${1:-zenodo}" && pwd)
SOURCE=${SOURCE:-head}
if command -v sha256sum > /dev/null; then SHA=(sha256sum); else SHA=(shasum -a 256); fi
export COPYFILE_DISABLE=1  # macOS tar: no ._ files

COMMIT=$(git rev-parse HEAD)
case "$SOURCE" in
  head)
    if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
      echo "make_archive.sh: uncommitted changes, which the archive would not contain (commit them, or SOURCE=worktree for a test)" >&2
      exit 1
    fi
    untracked=$(git ls-files --others --exclude-standard | grep -v '^zenodo/' || true)
    [ -z "$untracked" ] || echo "make_archive.sh: not in the archive (untracked): $(echo $untracked)" >&2
    DESCRIBE="\`$COMMIT\`";;
  worktree)
    DESCRIBE="\`$COMMIT\` with uncommitted changes";;
  *) echo "make_archive.sh: SOURCE is head or worktree" >&2; exit 1;;
esac

STAGE=$(mktemp -d)
trap 'rm -rf "$STAGE"' EXIT
mkdir -p "$STAGE/raspv"
echo "== sources ($SOURCE, $DESCRIBE)"
if [ "$SOURCE" = head ]; then
  git archive HEAD | tar -x -C "$STAGE/raspv"
else
  submodules=$(git submodule status | awk '{print $2}')
  git ls-files -z --cached --others --exclude-standard \
    | python3 -c 'import os, sys; skip = set(sys.argv[1:]); sys.stdout.write("".join(
        f + "\0" for f in sys.stdin.read().split("\0") if f and f not in skip and os.path.isfile(f)))' $submodules \
    | tar --null -T - -cf - | tar -xf - -C "$STAGE/raspv"
fi
# The submodules at the commits that the repository records (HEAD, or the index for worktree).
for sm in $(git submodule status | awk '{print $2}'); do
  [ -e "$sm/.git" ] || { echo "make_archive.sh: submodule $sm is not checked out (git submodule update --init)" >&2; exit 1; }
  if [ "$SOURCE" = head ]; then sha=$(git rev-parse "HEAD:$sm"); else sha=$(git rev-parse ":$sm"); fi
  git -C "$sm" archive --prefix="$sm/" "$sha" | tar -x -C "$STAGE/raspv"
done
# Files that are tracked but do not belong in the artifact: old patches and the abandoned 10-page paper.
rm -f "$STAGE/raspv/texput.log" "$STAGE"/raspv/paper/review-pass-*.diff "$STAGE/raspv/paper/main-10p.tex" \
  "$STAGE/raspv/artifact/claude-benchmarks-0001.patch" "$STAGE/raspv/seeds-2026-12-22.patch" \
  "$STAGE"/raspv/brasp/{encoder-fix-2026-12-22,encoder-fix-2026-12-22b,parser-fix-2026-12-22}.patch

echo "== datasets that git does not track"
for d in benchmarks/learning/flare benchmarks/learning/classic benchmarks/literature/data; do
  [ -f "$d/manifest.json" ] || { echo "make_archive.sh: $d/manifest.json missing" >&2; exit 1; }
  (cd "$d" && find . -mindepth 1 -maxdepth 1 -type d -print0 | tar --null -T - -cf -) | tar -xf - -C "$STAGE/raspv/$d"
done
[ -f benchmarks/learning/flare/LICENSE-FLaRe ] && cp benchmarks/learning/flare/LICENSE-FLaRe "$STAGE/raspv/benchmarks/learning/flare/"
find "$STAGE/raspv" -name .DS_Store -delete
# Every split that a manifest lists must be present with its checksum.
python3 - "$STAGE/raspv" <<'EOF'
import hashlib, json, sys
from pathlib import Path
root = Path(sys.argv[1])
for d in ('benchmarks/learning/flare', 'benchmarks/learning/classic', 'benchmarks/literature/data'):
    m = json.loads((root / d / 'manifest.json').read_text())
    want = {}
    for lang, info in m['languages'].items():
        splits = info.get('splits') or {k: v for k, v in info.items() if isinstance(v, dict) and 'sha256' in v}
        for split, s in splits.items():
            want[root / d / lang / s.get('file', split + '.csv')] = s['sha256']
    bad = [p for p, h in want.items() if not p.is_file() or hashlib.sha256(p.read_bytes()).hexdigest() != h]
    if bad:
        sys.exit(f'{d}: {len(bad)} of {len(want)} files missing or changed, e.g. {bad[0]}; regenerate them')
    print(f'{d}: {len(m["languages"])} languages, {len(want)} files as in its manifest')
EOF
# The samples of the random languages: drawn again with the recorded seed if they are not here (a few minutes).
if [ -f benchmarks/random_languages/data/sl-1/train.csv ]; then
  (cd benchmarks/random_languages/data && find . -mindepth 1 -maxdepth 1 -type d -print0 | tar --null -T - -cf -) \
    | tar -xf - -C "$STAGE/raspv/benchmarks/random_languages/data"
else
  (cd "$STAGE/raspv" && python3 benchmarks/random_languages/draw.py > /dev/null)
fi
(cd "$STAGE/raspv" && "${SHA[@]}" -c benchmarks/random_languages/SHA256SUMS > /dev/null) \
  || { echo "make_archive.sh: benchmarks/random_languages differs from its SHA256SUMS" >&2; exit 1; }
echo "benchmarks/random_languages: as in its SHA256SUMS"
echo "== home folders in the recorded results"
python3 - "$STAGE/raspv" <<'EOF'
# Write ~ for the authors' home folders, in this copy only. Checksums of the changed files that other
# files record are replaced by the new ones, until none is left.
import hashlib, re, sys
from pathlib import Path
root = Path(sys.argv[1])
HOME = re.compile(rb'(?<![\w~.])/(?:Users|home)/[A-Za-z][A-Za-z0-9_-]*')
files = [p for p in sorted(root.rglob('*')) if p.is_file() and not p.is_symlink()
         and p.relative_to(root).parts[0] not in ('abc', 'kind2', 'aaltaf') and b'\0' not in p.read_bytes()
         and p != root / 'artifact/make_archive.sh']
sums, changed = {}, set()
for p in files:
    old = p.read_bytes()
    new = HOME.sub(b'~', old)
    if new != old:
        p.write_bytes(new)
        sums[hashlib.sha256(old).hexdigest().encode()] = hashlib.sha256(new).hexdigest().encode()
        changed.add(p)
homes, rewritten = len(changed), 0
while sums:
    pattern, todo = re.compile(rb'\b(?:' + b'|'.join(sums) + rb')\b'), {}
    for p in files:
        old = p.read_bytes()
        new = pattern.sub(lambda m: sums[m[0]], old)
        if new != old:
            p.write_bytes(new)
            rewritten += 1
            todo[hashlib.sha256(old).hexdigest().encode()] = hashlib.sha256(new).hexdigest().encode()
    sums = todo
print(f'~ for the home folder in {homes} files; checksums adapted in {rewritten} files')
EOF
(cd "$STAGE/raspv" && python3 benchmarks/paper_claims.py | tail -1)
tar --no-xattrs -czf "$OUT/raspv-source.tar.gz" -C "$STAGE" raspv
echo "raspv-source.tar.gz: $(du -h "$OUT/raspv-source.tar.gz" | cut -f1)"

rm -rf "$OUT/reference-output" "$OUT/raspv-image.tar.gz"
SMOKE_TIME="about 5 minutes"
IMAGE_SIZE="about 3 GB"
if [ -n "${IMAGE:-}" ]; then
  if [ "${NOBUILD:-0}" != 1 ]; then
    # NuSMV for the build, if it was put there by hand; it is not part of raspv-source.tar.gz.
    for f in artifact/downloads/nusmv artifact/downloads/NuSMV-2.7.1-linux64.tar.xz; do
      [ ! -e "$f" ] || cp -R "$f" "$STAGE/raspv/artifact/downloads/"
    done
    echo "== docker build -t $IMAGE (log: $OUT/build.log)"
    docker build --progress=plain -f artifact/Dockerfile -t "$IMAGE" "$STAGE/raspv" > "$OUT/build.log" 2>&1 \
      || { tail -30 "$OUT/build.log"; exit 1; }
  fi
  docker image inspect "$IMAGE" > /dev/null
  IMAGE_SIZE="$(docker image inspect -f '{{.Size}}' "$IMAGE" | awk '{printf "%.1f GB", $1 / 1e9}')"
  echo "== reference output (smoke test, unit tests, steps 1 and 2 of README.md)"
  mkdir -p "$OUT/reference-output"
  start=$(date +%s)
  docker run --rm --network none "$IMAGE" bash artifact/smoke.sh > "$OUT/reference-output/smoke.txt" 2>&1 \
    || { cat "$OUT/reference-output/smoke.txt"; exit 1; }
  SMOKE_TIME="about $(( ($(date +%s) - start + 59) / 60 )) minutes"
  tail -1 "$OUT/reference-output/smoke.txt"
  docker run --rm --network none "$IMAGE" bash artifact/smoke.sh --unit-tests > "$OUT/reference-output/unit-tests.txt" 2>&1 \
    || { tail -30 "$OUT/reference-output/unit-tests.txt"; exit 1; }
  tail -1 "$OUT/reference-output/unit-tests.txt"
  docker run --rm --network none "$IMAGE" python3 benchmarks/paper_claims.py --verbose \
    > "$OUT/reference-output/claims.txt" 2>&1
  tail -1 "$OUT/reference-output/claims.txt"
  docker run --rm --network none "$IMAGE" bash -c '
    mkdir -p /tmp/session/dyck && cd /tmp/session
    grep -v "^[+-],$" /raspv/benchmarks/learning/classic/dyck-1/train.csv | head -300 > dyck/train.csv
    grep -v "^[+-],$" /raspv/benchmarks/learning/classic/dyck-1/test.csv > dyck/test.csv
    cp /raspv/benchmarks/learning/reference/classic/dyck-1.crasp dyck-ref.crasp
    /raspv/raspv crasp learn --data dyck/train.csv --alphabet a,b --out dyck.crasp --seed 1 | tail -1
    /raspv/raspv crasp score dyck.crasp dyck/test.csv | grep accuracy
    /raspv/raspv crasp verify equivalent dyck-ref.crasp dyck.crasp 2>&1 | tail -2; echo "exit code ${PIPESTATUS[0]}"
    cat dyck.crasp' > "$OUT/reference-output/session.txt" 2>&1
  sed -n '1,5p' "$OUT/reference-output/session.txt"
  echo "== docker save $IMAGE"
  docker save "$IMAGE" | gzip > "$OUT/raspv-image.tar.gz"
  echo "raspv-image.tar.gz: $(du -h "$OUT/raspv-image.tar.gz" | cut -f1)"
fi

python3 - "$REPO/artifact/ZENODO.md" "$OUT/README.md" "$DESCRIBE" "${DOI:-reserve it on Zenodo and pass it as DOI=...}" \
  "$IMAGE_SIZE" "$SMOKE_TIME" <<'EOF'
import sys
src, dst, commit, doi, size, smoke = sys.argv[1:]
text = open(src).read().replace('@COMMIT@', commit).replace('@DOI@', doi)
open(dst, 'w').write(text.replace('@IMAGE_SIZE@', size).replace('@SMOKE_TIME@', smoke))
EOF
cp LICENSE "$OUT/LICENSE.txt"
cd "$OUT"
FILES=(README.md LICENSE.txt raspv-source.tar.gz)
if [ -f raspv-image.tar.gz ]; then FILES+=(raspv-image.tar.gz $(find reference-output -type f | sort)); fi
"${SHA[@]}" "${FILES[@]}" > SHA256SUMS
rm -f raspv-cav27-artifact.zip
zip -q -0 raspv-cav27-artifact.zip "${FILES[@]}" SHA256SUMS
echo "== $OUT/raspv-cav27-artifact.zip ($(du -h raspv-cav27-artifact.zip | cut -f1)), from $DESCRIBE"
"${SHA[@]}" raspv-cav27-artifact.zip
