---
description: After a finished and deployed change, merge the branch into main and give the owner the new Android APK link.
---

Do this only when the owner asks (they usually say "merge with main and give me the APK").

1. Checks before the commit, from the repository root (each must print nothing or 0):
   - `git diff --cached --name-only | grep -cE 'builtin_(agent_|hentai_)?rules\.py|backend/rules\.py'` → 0
   - grep the staged diff for each of the four secret values (from the environment) → 0 matches
   - `git ls-files | grep -E '(^|/)\.env$|palmonbot/profiles/|palmonbot/my/'` → nothing
2. Commit on the working branch and push it.
3. Merge: `git fetch origin main`; if `git log --oneline HEAD..origin/main` shows commits, run
   `git merge --no-edit origin/main` (and tell the owner), then push the branch and `git push origin HEAD:main`.
4. If the commit touched `colabimagegen/android/**`, GitHub Actions builds the APK (about 10 minutes). Wait for it:
   ```bash
   S=$(git rev-parse --short=7 HEAD); for i in $(seq 1 40); do r=$(gh api "repos/AICodePlace/Electonics/actions/workflows/imagegen-apk.yml/runs?per_page=1" --jq '.workflow_runs[0] | [.head_sha[0:7],.status,.conclusion,.id] | @tsv'); case "$r" in $S*completed*) break;; esac; sleep 30; done; echo "$r"
   ```
5. If it failed: `J=$(gh api repos/AICodePlace/Electonics/actions/runs/<run id>/jobs --jq '.jobs[0].id'); gh api repos/AICodePlace/Electonics/actions/jobs/$J/logs | grep "e: "`,
   fix the Kotlin errors, and repeat from step 1.
6. Check the release was updated:
   `gh api repos/AICodePlace/Electonics/releases/tags/imagegen-latest --jq '[.target_commitish[0:7], (.assets[]|select(.name=="ImageGen.apk")|.updated_at)] | @tsv'`
7. Give the owner the link: https://github.com/AICodePlace/Electonics/releases/download/imagegen-latest/ImageGen.apk
