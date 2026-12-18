# Releasing

strims-openapi is published to Maven Central as `com.strims:strims-openapi`, through the
[Central Portal](https://central.sonatype.com). A published version can never be changed or deleted: if a release
has a problem, publish the next version.

## Credentials

The [Release workflow](.github/workflows/release.yml) uses the STRIMS-AB organization secrets that bbrun, DRef,
iconn and regl publish with. They're shared with the organization's public repositories, so this repository needs
no secrets of its own:

| Secret                   | What it holds                                                          |
|--------------------------|------------------------------------------------------------------------|
| `CENTRAL_TOKEN_USER`     | The username of the Central Portal user token                          |
| `CENTRAL_TOKEN_PASSWORD` | The password of that token                                             |
| `MAVEN_GPG_PRIVATE_KEY`  | The Strims signing key, `54E20D920B51BAB4` ("Strims <dev@strims.com>") |
| `MAVEN_GPG_PASSPHRASE`   | The key's passphrase                                                   |

A user token can't be displayed again after it's created, and it expires on the date chosen when it was made, which
the [user tokens page](https://central.sonatype.com/usertoken) shows. When it expires, generate a new one there and
update both `CENTRAL_TOKEN_*` organization secrets: every Strims project picks it up.

## One-time setup

The token belongs to the Central Portal account, so it can publish to every namespace verified on that account.
`com.strims` still has to be added to it:

1. Sign in to [central.sonatype.com](https://central.sonatype.com) with the account that publishes `org.bbrun`.
2. Under *Namespaces*, add `com.strims`. The portal shows a verification key: add it as a DNS TXT record on
   `strims.com`, then click *Verify*. The record can go once the namespace is verified.

## Each release

1. Check that the build on `main` is green.
2. In [CHANGELOG.md](CHANGELOG.md), turn *Unreleased* into the new version with today's date, start an empty
   *Unreleased* section above it, and update the links at the bottom. Commit and push.
3. Tag that commit and push the tag:

   ```bash
   git tag v0.2.0
   git push origin v0.2.0
   ```

   The [Release workflow](.github/workflows/release.yml) builds and tests that version, signs it and uploads it, then
   drafts a GitHub release with the version's section of the changelog. The version comes from the tag;
   `gradle.properties` keeps the `-SNAPSHOT` version that local builds use.

   If the changelog has no section for the version, the workflow stops before building. Delete the tag with
   `git push origin :refs/tags/v0.2.0` and `git tag -d v0.2.0`, fix the changelog, then tag again.
4. Open [Deployments](https://central.sonatype.com/publishing/deployments) on the Central Portal, check the files
   and the validation result, and click *Publish*. The release reaches Maven Central 10 to 30 minutes later.
5. Under [Releases](https://github.com/STRIMS-AB/strims-openapi/releases), check the draft and publish it.
6. Once Maven Central has the version, update it in the README's *Quick start*, and set `version` in
   [gradle.properties](gradle.properties) to the next `-SNAPSHOT`.

`.github/scripts/release-notes.sh 0.2.0` prints the notes a version's GitHub release gets.

To publish without the manual step, change `publishToMavenCentral()` to `publishToMavenCentral(true)` in
[processor/build.gradle](processor/build.gradle).

## Trying the artifacts locally

```bash
./gradlew publishToMavenLocal
```

This installs `com.strims:strims-openapi`, at the `-SNAPSHOT` version from [gradle.properties](gradle.properties), in
`~/.m2/repository`, without needing the signing key.
