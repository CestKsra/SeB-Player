# Contributing to SeB Player

Thanks for helping make SeB Player better.

## Reporting bugs

Use the bug-report template and include:

- Phone model and Android version
- SeB Player version (Settings → About)
- What you did, what you expected, what happened
- The in-app diagnostics summary, if you can copy it (it contains
  counts and states only — no titles, file names or paths)

## Proposing features

Use the feature-request template. SeB Player is deliberately calm and
offline-first: proposals that need an account, a backend for the
library, or pirate sources will be declined.

## Pull requests

- Keep changes focused; one fix or feature per PR.
- Do not commit keystores, passwords, tokens, personal data or
  `local.properties`.
- Run `gradle testDebugUnitTest` and say exactly what you verified.
- **A fix is not "fixed" from code, tests or logs alone.** Playback,
  layout and update changes need visible proof on a real phone before
  they are described as fixed.
- Never weaken the honest-labelling rules: the Vault is not
  "encrypted", previews are not "screenshots", and unverified builds
  are labelled unverified.

## License

By contributing, you agree your contributions are licensed under
GPL-3.0-only, the same license as the project.
