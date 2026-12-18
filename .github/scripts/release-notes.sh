#!/usr/bin/env bash
# Prints a version's section of CHANGELOG.md, without its heading: the notes of the version's GitHub release.
# Fails when the changelog has no notes for that version.
#
#   .github/scripts/release-notes.sh 1.2.3
set -euo pipefail

version="${1:?usage: release-notes.sh <version>, such as 1.2.3}"
changelog="$(dirname "$0")/../../CHANGELOG.md"

# The section runs from "## [<version>]" to the next "## " heading. Link definitions such as
# "[1.2.3]: https://..." are left out, and so are blank lines at either end.
notes=$(awk -v version="$version" '
    /^## / { if (found) exit; found = (index($0, "## [" version "]") == 1); next }
    !found || /^\[[^]]+\]: / { next }
    /^[ \t]*$/ { if (printed) blanks++; next }
    { while (blanks > 0) { print ""; blanks-- } print; printed = 1 }
' "$changelog")

if [[ -z "$notes" ]]; then
    echo "CHANGELOG.md has no notes under '## [$version]'" >&2
    exit 1
fi
printf '%s\n' "$notes"
