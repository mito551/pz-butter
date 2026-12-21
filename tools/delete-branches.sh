#!/usr/bin/env bash
# Delete local git branches named in a list file. Dry run unless --yes.
#
#   tools/delete-branches.sh LIST [--yes] [--with-worktrees] [--backup FILE]
#
# LIST: one branch name or glob per line (gs1-var-*), '#' starts a comment, blank lines ignored.
# Protected branches are never deleted: main, test-day, pz-42.22, pz-42.21, private/*.
# A branch checked out in a worktree is skipped, unless --with-worktrees: then a clean worktree is
# removed first (a dirty one is left alone and the branch kept).
# Only local branches; a branch also pushed somewhere is reported, the remote copy stays.
# A line 'wt:GLOB' removes clean worktrees whose path matches GLOB (absolute, or relative to the
# repo's parent folder: wt:pz-butter-wt/gate-1130/*), detached ones included; dirty ones are kept,
# the main checkout and worktrees of protected branches never match. Missing worktrees are pruned.
# --backup FILE: with --yes, first writes every listed branch to a git bundle; restore one with
# git fetch FILE BRANCH:BRANCH. If the bundle fails, nothing is deleted.
set -u
LIST="${1:-}"
[ -n "$LIST" ] && [ -f "$LIST" ] || { echo "usage: $0 LIST [--yes] [--with-worktrees] [--backup FILE]" >&2; exit 2; }
LIST="$(cd "$(dirname "$LIST")" && pwd)/$(basename "$LIST")"   # read after the cd below
shift
YES=0 WT=0 BACKUP=""
while [ $# -gt 0 ]; do
    a="$1"; shift
    case "$a" in
        --yes) YES=1 ;;
        --with-worktrees) WT=1 ;;
        --backup) [ -n "${1:-}" ] || { echo "--backup needs a file" >&2; exit 2; }; BACKUP="$(realpath -m "$1")"; shift ;;
        *) echo "unknown option: $a" >&2; exit 2 ;;
    esac
done

REPO="$(git rev-parse --show-toplevel 2>/dev/null)" || { echo "run inside the pz-butter repo" >&2; exit 2; }
cd "$REPO" || exit 2

protected() { case "$1" in main|test-day|pz-42.22|pz-42.21|private/*) return 0 ;; esac; return 1; }

# branch -> worktree path, for every worktree with a branch checked out
declare -A WTREE=()
path=""
while IFS= read -r line; do
    case "$line" in
        "worktree "*) path="${line#worktree }" ;;
        "branch refs/heads/"*) WTREE["${line#branch refs/heads/}"]="$path" ;;
    esac
done < <(git worktree list --porcelain)

MAIN="$(git worktree list --porcelain | sed -n '1s/^worktree //p')"
declare -A SEEN=()
branches=()
wtglobs=()
while IFS= read -r raw || [ -n "$raw" ]; do
    pat="${raw%%#*}"; pat="$(echo "$pat" | xargs)"
    [ -z "$pat" ] && continue
    if [ "${pat#wt:}" != "$pat" ]; then
        g="${pat#wt:}"; [ "${g#/}" = "$g" ] && g="$(dirname "$MAIN")/$g"
        wtglobs+=("$g"); continue
    fi
    found=0
    while IFS= read -r b; do
        [ -z "$b" ] && continue
        found=1
        [ -n "${SEEN[$b]:-}" ] && continue
        SEEN[$b]=1; branches+=("$b")
    done < <(git for-each-ref --format='%(refname:short)' "refs/heads/$pat")
    [ "$found" = 0 ] && echo "no local branch matches: $pat"
done < "$LIST"

[ "${#branches[@]}" = 0 ] && [ "${#wtglobs[@]}" = 0 ] && { echo "nothing to delete"; exit 0; }

if [ "$YES" = 1 ] && [ -n "$BACKUP" ] && [ "${#branches[@]}" -gt 0 ]; then
    [ -e "$BACKUP" ] && { echo "backup file exists, nothing deleted: $BACKUP" >&2; exit 1; }
    mkdir -p "$(dirname "$BACKUP")" && git bundle create "$BACKUP" "${branches[@]/#/refs/heads/}" || { echo "backup failed, nothing deleted" >&2; exit 1; }
fi

deleted=0 skipped=0
# worktrees named by wt: lines (path -> branch, empty when detached)
declare -A WTBRANCH=()
for b in "${!WTREE[@]}"; do WTBRANCH["${WTREE[$b]}"]="$b"; done
while IFS= read -r line; do
    w="${line#worktree }"
    [ "$w" = "$MAIN" ] || [ "$w" = "$REPO" ] && continue
    hit=0
    for g in "${wtglobs[@]}"; do [[ "$w" == $g ]] && hit=1; done
    [ "$hit" = 0 ] && continue
    wb="${WTBRANCH[$w]:-}"
    if [ -n "$wb" ] && protected "$wb"; then echo "KEEP   worktree $w (protected branch $wb)"; skipped=$((skipped + 1)); continue; fi
    [ -d "$w" ] || { echo "PRUNE  worktree $w (folder gone)"; continue; }
    if [ -n "$(git -C "$w" status --porcelain 2>/dev/null)" ]; then
        echo "KEEP   worktree $w (uncommitted changes)"; skipped=$((skipped + 1)); continue
    fi
    if [ "$YES" = 0 ]; then echo "WOULD  remove worktree $w (${wb:-detached})"; continue; fi
    if git worktree remove "$w"; then
        echo "REMOVED worktree $w"; deleted=$((deleted + 1))
        [ -n "$wb" ] && unset "WTREE[$wb]"   # its branch is free to delete below
    else echo "KEEP   worktree $w (remove failed)"; skipped=$((skipped + 1)); fi
done < <(git worktree list --porcelain | grep '^worktree ')
[ "$YES" = 1 ] && git worktree prune
for b in "${branches[@]}"; do
    info="$(git log -1 --format='%h %cs %s' "$b" | cut -c1-70)"
    merged="not in test-day"
    git merge-base --is-ancestor "$b" test-day 2>/dev/null && merged="in test-day"
    remote=""
    r="$(git for-each-ref --format='%(refname:short)' "refs/remotes/*/$b" | tr '\n' ' ')"
    [ -n "$r" ] && remote=" [also pushed: ${r% }]"
    if protected "$b"; then echo "KEEP   $b (protected)"; skipped=$((skipped + 1)); continue; fi
    w="${WTREE[$b]:-}"
    if [ -n "$w" ]; then
        if [ "$WT" = 0 ]; then echo "KEEP   $b (checked out in $w; pass --with-worktrees)"; skipped=$((skipped + 1)); continue; fi
        if [ -n "$(git -C "$w" status --porcelain 2>/dev/null)" ]; then
            echo "KEEP   $b (worktree $w has uncommitted changes)"; skipped=$((skipped + 1)); continue
        fi
    fi
    if [ "$YES" = 0 ]; then
        echo "WOULD  delete $b  ($info; $merged)${w:+ and remove worktree $w}$remote"
        continue
    fi
    if [ -n "$w" ]; then
        git worktree remove "$w" || { echo "KEEP   $b (worktree remove failed)"; skipped=$((skipped + 1)); continue; }
    fi
    if git branch -D "$b" >/dev/null; then
        echo "DELETED $b  ($info; $merged)$remote"; deleted=$((deleted + 1))
    else
        echo "FAILED $b"; skipped=$((skipped + 1))
    fi
done

if [ "$YES" = 0 ]; then
    echo "dry run: nothing deleted. Re-run with --yes to delete."
else
    echo "deleted $deleted, kept $skipped. 'git reflog' or the commit hashes above restore a branch: git branch <name> <hash>"
fi
