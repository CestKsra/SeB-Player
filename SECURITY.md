# Security Policy

## Reporting a vulnerability

Please do **not** open a public issue for a security problem.
Report it privately through GitHub's private vulnerability reporting
for this repository (Security → Report a vulnerability), with:

- Affected version
- Steps to reproduce
- Impact you believe it has

You will get an acknowledgement, and a fix or mitigation plan before
any public disclosure.

## Scope notes

- The Vault is hidden, PIN/fingerprint-locked storage. It is **not
  encrypted**, and that limitation is documented rather than treated
  as a vulnerability by itself. Bypasses of the PIN/fingerprint gate
  itself are in scope.
- Update downloads are verified by size and SHA-256 before install.
  Ways to make the app install an unverified package are in scope.
- Never send real passwords, tokens or personal files in a report;
  a minimal reproduction is enough.
