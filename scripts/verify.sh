#!/usr/bin/env bash
# kuul loop verifier: the independent check every development loop ends with.
#
# It does not trust the agent that wrote the code. It re-derives the answer from the repo:
# constitution guards (C3–C7) by static scan, site zh/en parity, then the real builds.
#
#   scripts/verify.sh            # guards + Maven verify + site build
#   scripts/verify.sh --fast     # guards only (seconds; use inside a task loop)
#   scripts/verify.sh --no-site  # skip the site build
#
# Output: one PASS / FAIL / SKIP line per check, then a summary. Exit code 1 if anything failed.
# Works with macOS bash 3.2 (no associative arrays).

set -u
cd "$(dirname "$0")/.."

FAST=0
SITE=1
for arg in "$@"; do
  case "$arg" in
    --fast) FAST=1 ;;
    --no-site) SITE=0 ;;
    -h|--help) sed -n '2,13p' "$0"; exit 0 ;;
    *) echo "unknown option: $arg" >&2; exit 2 ;;
  esac
done

pass=0; fail=0; skip=0
ok()   { pass=$((pass+1)); printf '  \033[32mPASS\033[0m  %s\n' "$1"; }
bad()  { fail=$((fail+1)); printf '  \033[31mFAIL\033[0m  %s\n' "$1"; [ -n "${2:-}" ] && printf '%s\n' "$2" | sed 's/^/          /'; }
skp()  { skip=$((skip+1)); printf '  \033[33mSKIP\033[0m  %s\n' "$1"; }

# grep over Java/Kotlin/YAML/XML sources only, never build output or node_modules.
src_grep() { # pattern, paths...
  local pattern="$1"; shift
  grep -rnE "$pattern" "$@" \
    --include='*.java' --include='*.kt' --include='*.xml' --include='*.yaml' --include='*.yml' --include='*.properties' \
    --exclude-dir=target --exclude-dir=node_modules 2>/dev/null
}

# A guard: fail with the matching lines if the pattern appears.
forbid() { # name, pattern, paths...
  local name="$1" pattern="$2"; shift 2
  local hits; hits=$(src_grep "$pattern" "$@")
  if [ -n "$hits" ]; then bad "$name" "$hits"; else ok "$name"; fi
}

echo "── Constitution guards"

forbid "C3  kuul-core has no Spring AI import" \
  'import[[:space:]]+(static[[:space:]]+)?org\.springframework\.ai\.' kuul-core

forbid "C3  kuul-core has no Spring AI dependency" \
  '<groupId>org\.springframework\.ai</groupId>' kuul-core/pom.xml

# Spring AI may only appear in kuul-provider and kuul-tool (plus the BOM in the root POM).
others=""
for m in kuul-storage kuul-governance kuul-memory kuul-channel kuul-web kuul-cli kuul-boot; do
  h=$(src_grep 'import[[:space:]]+(static[[:space:]]+)?org\.springframework\.ai\.|<groupId>org\.springframework\.ai</groupId>' "$m")
  [ -n "$h" ] && others="$others$h"$'\n'
done
if [ -n "$others" ]; then bad "C3  Spring AI only in kuul-provider / kuul-tool" "$others"; else ok "C3  Spring AI only in kuul-provider / kuul-tool"; fi

forbid "C4  internal tool execution is never switched on" \
  'internalToolExecutionEnabled\(\s*true\s*\)|internal-tool-execution-enabled:\s*true' .

# If code builds Spring AI chat options, it must say internalToolExecutionEnabled(false) somewhere.
if [ -n "$(src_grep 'ToolCallingChatOptions|OpenAiChatOptions' kuul-provider kuul-tool)" ]; then
  if [ -n "$(src_grep 'internalToolExecutionEnabled\(\s*false\s*\)' kuul-provider kuul-tool)" ]; then
    ok "C4  chat options set internalToolExecutionEnabled(false)"
  else
    bad "C4  chat options set internalToolExecutionEnabled(false)" "Spring AI chat options are built but internal tool execution is never turned off."
  fi
else
  skp "C4  chat options set internalToolExecutionEnabled(false) (no chat options yet)"
fi

forbid "C6  no ChatModel lookup by Bean type" \
  'getBeansOfType\(\s*ChatModel|ObjectProvider<\s*ChatModel|List<\s*ChatModel\s*>|Map<\s*String\s*,\s*ChatModel\s*>.*@Autowired|@Autowired[^;]*ChatModel' .

forbid "C6  no Spring AI starter / auto-configuration" \
  '<artifactId>spring-ai-starter-|<artifactId>spring-ai-autoconfigure|spring-ai-.*-spring-boot-starter' .

forbid "C5  Shell never runs through a shell interpreter" \
  '"(ba|z)?sh"\s*,\s*"-c"|Runtime\.getRuntime\(\)\.exec\(' kuul-tool kuul-core

forbid "C5  HTTP client does not auto-follow redirects" \
  'followRedirects\(\s*(HttpClient\.)?Redirect\.(NORMAL|ALWAYS)\s*\)|setInstanceFollowRedirects\(\s*true\s*\)' kuul-tool

forbid "C5  API keys are not compared with equals()" \
  '[Aa]pi[Kk]ey[A-Za-z]*\.equals\(|\.equals\([A-Za-z.]*[Aa]pi[Kk]ey' kuul-web

forbid "C7  no JPA / Hibernate" \
  'spring-boot-starter-data-jpa|<groupId>org\.hibernate|jakarta\.persistence\.' .

forbid "C7  no ddl-auto" \
  'ddl-auto' .

forbid "C7  no vector store" \
  'spring-ai-.*vector|pgvector|milvus|qdrant|chroma|weaviate|VectorStore' .

forbid "C1  kuul-cli does not depend on kuul-boot" \
  '<artifactId>kuul-boot</artifactId>' kuul-cli/pom.xml

secrets=$(git grep -nIE '(sk-[A-Za-z0-9]{32,}|AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY-----)' -- . ':!scripts/verify.sh' 2>/dev/null)
if [ -n "$secrets" ]; then bad "C5  no plaintext secrets in tracked files" "$secrets"; else ok "C5  no plaintext secrets in tracked files"; fi

echo "── Website"

if [ -d site/docs ]; then
  zh=$(cd site/docs && ls *.md | sort); en=$(cd site/en/docs 2>/dev/null && ls *.md | sort)
  if [ "$zh" = "$en" ]; then ok "zh and en have the same doc pages ($(echo "$zh" | wc -l | tr -d ' ') each)"
  else bad "zh and en have the same doc pages" "$(diff <(echo "$zh") <(echo "$en"))"; fi

  cn_img=$(grep -nE '/images/[0-9]' site/en/docs/*.md site/en/index.md 2>/dev/null)
  if [ -n "$cn_img" ]; then bad "English pages only use English diagrams" "$cn_img"; else ok "English pages only use English diagrams"; fi

  missing=""
  for f in site/public/images/[0-9]*.svg; do
    b=$(basename "$f")
    grep -rqs "/images/$b" site/docs site/.vitepress/theme || continue   # unused on the site
    [ -f "site/public/images/en/$b" ] || missing="$missing$b"$'\n'
  done
  if [ -n "$missing" ]; then bad "every diagram used in Chinese has an English copy" "$missing"; else ok "every diagram used in Chinese has an English copy"; fi
else
  skp "website checks (no site/)"
fi

if [ "$FAST" = 1 ]; then
  echo "── Builds"; skp "Maven verify (--fast)"; skp "site build (--fast)"
else
  echo "── Builds"
  if [ -z "${JAVA_HOME:-}" ] && [ -d "$HOME/Tools/Language/JVM/jdk-21.0.8.jdk/Contents/Home" ]; then
    export JAVA_HOME="$HOME/Tools/Language/JVM/jdk-21.0.8.jdk/Contents/Home"
  fi
  log=$(mktemp)
  if ./mvnw -q -B verify >"$log" 2>&1; then ok "Maven verify (compile, test, package)"
  else bad "Maven verify (compile, test, package)" "$(tail -30 "$log")"; fi
  rm -f "$log"

  if [ "$SITE" = 1 ] && [ -d site ]; then
    if [ -d site/node_modules ]; then
      log=$(mktemp)
      if (cd site && npm run -s docs:build) >"$log" 2>&1; then ok "site build (incl. dead links)"
      else bad "site build (incl. dead links)" "$(tail -30 "$log")"; fi
      rm -f "$log"
    else
      skp "site build (run: cd site && npm ci)"
    fi
  else
    skp "site build"
  fi
fi

echo
printf 'verify: %d passed, %d failed, %d skipped\n' "$pass" "$fail" "$skip"
[ "$fail" = 0 ]
