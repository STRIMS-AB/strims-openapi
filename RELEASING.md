# Releasing

strims-openapi is published to Maven Central as `com.strims:strims-openapi`, through the
[Central Portal](https://central.sonatype.com). A published version can never be changed or deleted: if a release
has a problem, publish the next version.

## One-time setup

1. **Sign in** to [central.sonatype.com](https://central.sonatype.com).
2. **Verify the namespace.** Under *Namespaces*, add `com.strims`. The portal shows a verification key: add it as a
   DNS TXT record on `strims.com`, then click *Verify*. The record can go once the namespace is verified.
3. **Generate a user token** under *Account* → *Generate User Token*. It's a username and password pair made for
   publishing, not your login.
4. **Create a signing key.** Central only accepts signed files, and checks the signatures against public keyservers:

   ```bash
   gpg --quick-generate-key "STRIMS AB <dev@strims.com>" rsa4096 sign 3y
   gpg --list-secret-keys --keyid-format long dev@strims.com
   gpg --keyserver keyserver.ubuntu.com --send-keys <key id>
   ```

   The key id is the part after `rsa4096/` in the listing.
5. **Add the secrets** to this repository, under *Settings* → *Secrets and variables* → *Actions*:

   | Secret                   | Value                                               |
   |--------------------------|-----------------------------------------------------|
   | `MAVEN_CENTRAL_USERNAME` | The user token's username                           |
   | `MAVEN_CENTRAL_PASSWORD` | The user token's password                           |
   | `SIGNING_KEY`            | The output of `gpg --export-secret-keys --armor <key id>`, all of it |
   | `SIGNING_KEY_PASSWORD`   | The passphrase you gave the key                     |

## Each release

1. Check that the build on `main` is green.
2. Tag the commit and push the tag:

   ```bash
   git tag v0.1.0
   git push origin v0.1.0
   ```

   The [Release workflow](.github/workflows/release.yml) builds and tests that version, signs it and uploads it.
   The version comes from the tag; `gradle.properties` keeps the `-SNAPSHOT` version that local builds use.
3. Open [Deployments](https://central.sonatype.com/publishing/deployments) on the Central Portal, check the files
   and the validation result, and click *Publish*. The release reaches Maven Central 10 to 30 minutes later.
4. Optionally, create a GitHub release from the tag with the notable changes.

To publish without the manual step, change `publishToMavenCentral()` to `publishToMavenCentral(true)` in
[processor/build.gradle](processor/build.gradle).

## Trying the artifacts locally

```bash
./gradlew publishToMavenLocal
```

This installs `com.strims:strims-openapi:0.1.0-SNAPSHOT` in `~/.m2/repository`, without needing the signing key.
