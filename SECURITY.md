# Security policy

## Reporting a vulnerability

Please report a vulnerability privately, through
[GitHub's private vulnerability reporting](https://github.com/STRIMS-AB/strims-openapi/security/advisories/new),
and not in a public issue. Say which version is affected, what an attacker could do, and how to reproduce it. The
report stays private until a fix is released.

## Supported versions

Fixes go into the next release. While the version is 0.x, only the latest release is supported.

## Scope

strims-openapi runs inside `javac`, on your own sources, and adds nothing to your application at runtime. The
document it writes describes your API: whether it's served, for example from `META-INF/resources`, is up to you.
