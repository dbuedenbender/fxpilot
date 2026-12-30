#!/usr/bin/env bash
# Prints the state of the GitHub release of a tag: absent, draft or published. Drafts are visible only with write
# access. A failed API call fails the script instead of looking like an absent release.
#   GH_TOKEN=... .github/release-state.sh v1.3.0
set -euo pipefail

releases="$(gh release list --limit 1000 --json tagName,isDraft --jq '.[] | "\(.tagName) \(.isDraft)"')"
case "$(printf '%s\n' "$releases" | awk -v tag="$1" '$1 == tag { print $2 }')" in
    "") echo absent ;;
    true) echo draft ;;
    false) echo published ;;
    *) echo "several releases for $1; delete the extra drafts" >&2; exit 1 ;;
esac
