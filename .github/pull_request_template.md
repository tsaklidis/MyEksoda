<!-- See CONTRIBUTING.md. Never paste a real receipt link here. -->

## What and why

<!-- What the change does, and the issue it closes (Closes #123). -->

## How it was tested

<!-- The tests added, and what you tried in the app. Screenshots for UI changes. -->

## Checklist

- [ ] `make check` passes locally
- [ ] New code paths have tests, error paths included
- [ ] New strings are in `values/`, `values-el/` and `values-en/`
- [ ] A schema change has a migration and a `MigrationTest` case
- [ ] `docs/codemap/SYMBOLS.md` committed as `make check` left it; the topic file updated if
      the change alters a pipeline step, a pattern or a rule
- [ ] Release: `make bump` committed with release notes, or left for the maintainer, or the
      pull request ships no release (docs, CI or scripts only)
