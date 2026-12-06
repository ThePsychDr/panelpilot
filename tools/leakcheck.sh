#!/usr/bin/env bash
# Fails (exit 1) if personal handles, hosts, addresses, signing material or machine paths appear anywhere in the
# repo, its git history, the embedded web bundle, or any extra path / unzipped .tpk passed as an argument.
#
#   tools/leakcheck.sh                      # whole repo + git history
#   tools/leakcheck.sh path/to/unzipped-tpk # also scan a package directory (or a .tpk file) as binary-safe text
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 2

# Case-insensitive fixed strings. Generic public patterns stay in the repo;
# personal/local patterns can be supplied via LEAKCHECK_EXTRA_FILE (never committed).
PATTERNS=(
  'Co-Authored-By' 'BEGIN PRIVATE KEY' 'BEGIN RSA PRIVATE KEY' 'ghp_' 'gho_'
)
EXTRA_FILE="${LEAKCHECK_EXTRA_FILE:-$HOME/.secrets/leakcheck_patterns.txt}"
if [ -f "$EXTRA_FILE" ]; then
  while IFS= read -r p; do
    [ -n "$p" ] && PATTERNS+=("$p")
  done < "$EXTRA_FILE"
fi
FILE_GLOBS=( '*.p12' '*.pfx' '*.tpk' 'author-signature.xml' 'signature1.xml' )
PUBLIC_IDENTITY='ThePsychDr <ThePsychDr@users.noreply.github.com>'

hits=0
report() { echo "LEAK: $1"; hits=$((hits + 1)); }

grep_args=()
for p in "${PATTERNS[@]}"; do grep_args+=(-e "$p"); done

echo "== tracked/untracked text files =="
while IFS= read -r line; do report "$line"; done < <(
  grep -rniIF "${grep_args[@]}" . \
    --exclude-dir=.git --exclude-dir=bin --exclude-dir=obj --exclude-dir=.build \
    --exclude-dir=build --exclude-dir=.gradle \
    --exclude-dir=__pycache__ --exclude-dir=.pytest_cache \
    --exclude=leakcheck.sh 2>/dev/null
)

echo "== forbidden file names =="
find_args=()
for g in "${FILE_GLOBS[@]}"; do find_args+=(-o -name "$g"); done
while IFS= read -r f; do report "forbidden file: $f"; done < <(
  find . \( -name .git -o -name bin -o -name obj -o -name .build -o -name build -o -name .gradle \) -prune -o \
         -type f \( -false "${find_args[@]}" \) -print 2>/dev/null
)

echo "== embedded web bundle (decompressed) =="
if [ -f src/res/web/index.html.gz ]; then
  while IFS= read -r line; do report "index.html.gz: $line"; done < <(
    gzip -dc src/res/web/index.html.gz | grep -niF "${grep_args[@]}" 2>/dev/null
  )
fi

echo "== git history =="
if [ -d .git ] && git rev-parse --verify HEAD >/dev/null 2>&1; then
  ids="$(git log --all --format='%an <%ae>%n%cn <%ce>' | sort -u)"
  if [ "$ids" != "$PUBLIC_IDENTITY" ]; then report "git identities differ from public identity: $(echo "$ids" | tr '\n' ';')"; fi
  while IFS= read -r line; do report "git log: $line"; done < <(
    git log --all --format='%an <%ae>%n%cn <%ce>%n%B' | grep -niF "${grep_args[@]}" 2>/dev/null
  )
  while IFS= read -r f; do report "forbidden file in history: $f"; done < <(
    git log --all --name-only --format= | sort -u | grep -Ei '\.(p12|pfx|tpk)$|author-signature\.xml$|signature1\.xml$'
  )
else
  echo "(no commits yet)"
fi

for extra in "$@"; do
  echo "== extra: $extra =="
  target="$extra"
  tmp=""
  if [ -f "$extra" ]; then
    tmp="$(mktemp -d)"; unzip -q "$extra" -d "$tmp" 2>/dev/null || { report "cannot unzip $extra"; continue; }
    target="$tmp"
  fi
  while IFS= read -r line; do report "$extra: $line"; done < <(
    grep -rlaiF "${grep_args[@]}" "$target" 2>/dev/null
  )
  while IFS= read -r f; do report "$extra: forbidden file $f"; done < <(
    find "$target" -type f \( -name author-signature.xml -o -name 'signature*.xml' -o -name '*.p12' \) 2>/dev/null
  )
  [ -n "$tmp" ] && rm -rf "$tmp"
done

if [ "$hits" -eq 0 ]; then
  echo "leakcheck: 0 leaks"
  exit 0
fi
echo "leakcheck: $hits leak(s)"
exit 1
