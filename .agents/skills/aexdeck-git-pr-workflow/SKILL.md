---
name: aexdeck-git-pr-workflow
description: >-
  Use this skill when creating branches, committing changes, pushing code,
  opening Pull Requests / Merge Requests (PR/MR), syncing local main with
  origin/main, or preparing a release for AEXDeck. Enforces the
  protected-main branch workflow where direct pushes to main are prohibited.
---

# Protected `main` & PR/MR Workflow Runbook

The `main` branch on `origin` (`github.com/ardinal03/aexdeck`) is **branch-protected**. Direct pushes to `origin/main` are strictly prohibited.

## 1. Non-Negotiable Git Rules

1. **Never push directly to `main`** (`git push origin main` is forbidden).
2. **Every change goes through a PR/MR** from a dedicated branch targeting `main`:
   - Feature work: `feat/<short-slug>`
   - Bug fixes: `fix/<short-slug>`
   - Maintenance / docs / CI: `chore/<short-slug>`
   - Unified SemVer releases: `release/vX.Y.Z`
3. **Never tag a release on an unmerged branch.** Create and push `vX.Y.Z` tags ONLY on `main` after the `release/vX.Y.Z` PR/MR has passed CI and been merged into `origin/main`.
4. **Never force-push `main`** or rewrite shared history.
5. **Strict local Git identity (`ardinal03` only):** Only `ardinal03 <ardinal.arif.s@gmail.com>` is allowed to commit and push in this local repository. Before committing or pushing, verify `git config user.name` == `ardinal03` and `git config user.email` == `ardinal.arif.s@gmail.com`, and never bypass `.git/hooks/{pre-commit,pre-push}` with `--no-verify`.

## 2. Standard PR/MR Flow

### A. Starting Fresh From `origin/main`

```bash
git fetch origin main
git checkout -b feat/<short-slug> origin/main
```

### B. Moving Local Commits or Dirty Work Off `main`

If work or local commits were accidentally made on local `main` before branching:

```bash
# 1. Create and switch to the PR/MR branch (keeps all local commits & working tree edits)
git checkout -b release/vX.Y.Z

# 2. Commit your changes on the branch
git status
git add <files>
git commit -m "<concise imperative message>"

# 3. Reset local main pointer cleanly back to origin/main (optional, keeps local main in sync)
git branch -f main origin/main
```

### C. Pre-Push Verification & Push

1. Run the appropriate verification gate before pushing:
   - Regular PR/MR: `./scripts/daily-check.sh --quick` (or full `./scripts/daily-check.sh` for cross-stack / protocol changes).
   - Release PR/MR: `./.agents/skills/aexdeck-release-and-packaging/scripts/preflight-release.sh`.
2. Push the branch to `origin`:
   ```bash
   git push -u origin <branch-name>
   ```

### D. Opening the PR / MR

- **If `gh` CLI is installed & authenticated:**
  ```bash
  gh pr create --base main --head <branch-name> \
    --title "<Concise PR title>" \
    --body "## Summary
  - ...

  ## Verification
  - [x] Go lint/vet/race tests
  - [x] Android Detekt/unit tests/Lint/R8
  - [x] Security invariants & protocol lockstep (if applicable)"
  ```
- **If `gh` CLI is not installed:** Open the GitHub compare URL directly:
  ```text
  https://github.com/ardinal03/aexdeck/compare/main...<branch-name>?expand=1
  ```

## 3. Post-Merge Sync & Release Tagging

Once CI checks are green and the PR/MR is merged into `main` on GitHub:

```bash
git checkout main
git pull --ff-only origin main
git branch -d <branch-name>
```

For a release PR (`release/vX.Y.Z`), tag the merged `main` commit ONLY after pulling `origin/main`:

```bash
git tag -a vX.Y.Z -m "Release vX.Y.Z"
git push origin vX.Y.Z
```
