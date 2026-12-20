#!/usr/bin/env bash
# Opens a pull request that merges the newest release of Xendroid+ into main, if it isn't there yet.
#
# Run by .github/workflows/xendroid-releases.yml. With DRY_RUN=true it only reports what it would do.
set -euo pipefail

upstream=https://github.com/phforner0/Xendroid-Plus.git
base="${BASE:-main}"
dry_run="${DRY_RUN:-false}"

git fetch --quiet origin "$base"
git fetch --quiet --no-tags "$upstream" '+refs/tags/*:refs/upstream-tags/*'

releases="$(git for-each-ref --format='%(refname:lstrip=2)' refs/upstream-tags |
  grep -E '^XenDroid-v[0-9]+-[0-9a-f]+$' | sort -V)"
if [[ -z "$releases" ]]; then
  echo "No Xendroid+ release tags found" >&2
  exit 1
fi

current=""
for release in $(sort -rV <<< "$releases"); do
  if git merge-base --is-ancestor "refs/upstream-tags/$release" "origin/$base"; then
    current="$release"
    break
  fi
done

tag="$(tail -1 <<< "$releases")"
if [[ "$tag" == "$current" ]] || git merge-base --is-ancestor "refs/upstream-tags/$tag" "origin/$base"; then
  echo "$base has Xendroid+ ${current:-?}; no newer release"
  exit 0
fi

branch="upstream/$tag"
if git ls-remote --exit-code --heads origin "$branch" > /dev/null; then
  echo "$branch already exists, so its pull request is open or was closed"
  exit 0
fi

git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
git checkout --quiet -B "$branch" "origin/$base"
conflicts=""
if ! git merge --quiet --no-edit -m "Merge Xendroid+ $tag" "refs/upstream-tags/$tag"; then
  conflicts="$(git diff --name-only --diff-filter=U)"
  git merge --abort
  # The branch is then Xendroid+'s release as is, and the pull request shows the conflicts.
  git checkout --quiet -B "$branch" "refs/upstream-tags/$tag^{commit}"
fi

number="$(sed -E 's/^XenDroid-v([0-9]+)-.*/\1/' <<< "$tag")"
if [[ -z "$conflicts" ]]; then
  # The app's version is made of the build it's based on.
  perl -pi -e "s/^def xendroidVersion = \\d+/def xendroidVersion = $number/" app/build.gradle
  git diff --quiet app/build.gradle ||
    git commit --quiet -m "build: base the version on Xendroid+ build $number" app/build.gradle
fi

if [[ "$dry_run" == true ]]; then
  echo "Would push $branch and open a pull request to merge Xendroid+ $tag into $base."
  if [[ -n "$conflicts" ]]; then
    printf 'The merge conflicts in:\n%s\n' "$conflicts"
  else
    git diff --stat "origin/$base" HEAD | tail -1
  fi
  exit 0
fi

git push --quiet origin "$branch"

body="Xendroid+ $tag is [out](https://github.com/phforner0/Xendroid-Plus/releases/tag/$tag). This merges it into $base."
if [[ -n "$conflicts" ]]; then
  body+="

The merge conflicts, so this branch is Xendroid+ $tag as released. To resolve it:

\`\`\`sh
git fetch origin
git checkout $branch
git merge origin/$base
# fix the conflicts, set xendroidVersion in app/build.gradle to $number, then
git commit
git push origin $branch
\`\`\`

Conflicting files:

$(sed 's/^/- `/; s/$/`/' <<< "$conflicts")"
else
  body+="

The Android build runs on this branch; its APK is attached to the run."
fi
body+="

After merging and testing it, tag the merge commit \`$number-romm.1\` to publish a release."

gh pr create --repo "$GITHUB_REPOSITORY" --base "$base" --head "$branch" \
  --title "Merge Xendroid+ $tag" --body "$body"

if [[ -z "$conflicts" ]]; then
  gh workflow run android.yml --repo "$GITHUB_REPOSITORY" --ref "$branch"
fi
