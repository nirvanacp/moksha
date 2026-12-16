#!/bin/sh
# Installs the branch name hooks in every repository of the workspace. npm run setup runs it; run
# it again after cloning another applet repository:
#   sh tools/git-hooks/install.sh
#
# reference-transaction and pre-push, with the branch name rule they share, go into the Moksha
# repository, the framework submodule and every git repository in the applets folder, as hacklet.workspace.json names
# them (node tools/workspace.mjs repositories). Worktrees share their repository's hooks, so they
# need no install of their own. Existing hooks of the same name are replaced.

hooks=$(cd "$(dirname "$0")" && pwd)
root=$(git -C "$hooks" rev-parse --show-toplevel) || exit 1

# Links one hook into the hooks directory of the repository at $1.
link() {
  target=$(git -C "$1" rev-parse --path-format=absolute --git-path hooks) || return
  mkdir -p "$target"
  ln -sf "$hooks/$2" "$target/$2"
  echo "installed $2 in $1"
}

repositories=$(node "$root/tools/workspace.mjs" repositories) || exit 1
printf '%s\n' "$repositories" | while IFS= read -r repository; do
  link "$repository" reference-transaction
  link "$repository" pre-push
done
