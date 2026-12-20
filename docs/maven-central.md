# Maven Central publishing

FxPilot uses the Sonatype Central Portal and the `central-publishing-maven-plugin`.

## 1. Verify the namespace

1. Sign in at https://central.sonatype.com/ with GitHub.
2. Add and verify the namespace `io.github.dbuedenbender`.
3. The verification uses the GitHub account `dbuedenbender`.

## 2. Create a signing key

A dedicated GPG key is used only for release signing.

```bash
gpg --quick-generate-key "dbuedenbender <dbuedenbender@users.noreply.github.com>" rsa4096 cert,sign 2y
```

Export and upload the public key:

```bash
FPR=$(gpg --with-colons --list-secret-keys --fingerprint | awk -F: '/^fpr:/ {print $10; exit}')
gpg --armor --export "$FPR" > public-key.asc
gpg --keyserver keyserver.ubuntu.com --send-keys "$FPR"
```

Export the private key for the GitHub secret:

```bash
gpg --armor --export-secret-keys "$FPR" > private-key.asc
```

Do not commit `private-key.asc` or the passphrase.

## 3. Create a Central Portal token

In the Central Portal, open the account menu and generate a user token. It consists of a username and a password.

## 4. Configure GitHub secrets

```bash
gh secret set MAVEN_CENTRAL_USERNAME --repo dbuedenbender/fxpilot
gh secret set MAVEN_CENTRAL_PASSWORD --repo dbuedenbender/fxpilot
gh secret set MAVEN_GPG_PRIVATE_KEY --repo dbuedenbender/fxpilot < private-key.asc
gh secret set MAVEN_GPG_PASSPHRASE --repo dbuedenbender/fxpilot
```

## 5. Trigger the release workflow

For an existing tag:

```bash
gh workflow run release.yml --repo dbuedenbender/fxpilot --ref v1.3.0
```

`main` normally carries the next `-SNAPSHOT` version (for example `1.3.1-SNAPSHOT`), so a jar built from a
branch cannot be mistaken for a release. For a new version, change `project.version` to the release version and
update `CHANGELOG`, then push a matching tag:

```bash
git tag -a v1.3.0 -m "FxPilot 1.3.0"
git push origin v1.3.0
```

The workflow refuses to publish unless it runs on the tag that matches `project.version` (`v1.3.0` for `1.3.0`); a manual dispatch from a branch fails before anything is deployed. After the release, set `project.version` to the next `-SNAPSHOT` on `main`.

## 6. Publish in the Central Portal

`autoPublish` is `false`. After a successful workflow run:

1. Open the Central Portal.
2. Review the deployment.
3. Publish the release.

## 7. Update the launcher scripts

`scripts/fxpilot-mcp.cmd`, `scripts/fxpilot-mcp.sh` and `scripts/fxpilot-jar.ps1` download the default version and check it against a SHA-256 stored in the script.

Run this after the deployment is published in the portal, not before: the hash comes from `fxpilot-<version>.jar.sha256` on Maven Central, and a launcher that checks the new version against the previous hash would reject every download.

```bash
scripts/pin-release.sh 1.3.0
```

```powershell
scripts\pin-release.ps1 -Version 1.3.0
```

Both scripts set the version and the hash in the three launcher scripts and the Claude Code plugin launcher (`-Sha256` / a second argument pins a hash you already have). `LauncherScriptsTest` fails if they disagree. The release workflow prints a warning as long as the launchers still pin the previous version.

## Local signing test

```bash
export MAVEN_GPG_PASSPHRASE="..."
./mvnw -Prelease -DskipTests verify
```

This signs the jars locally without uploading them.
