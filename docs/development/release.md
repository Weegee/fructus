# Make a release

A release is an APK on a GitHub release, signed by CI. Nobody signs on a laptop. The tag is
`vMAJOR.MINOR.PATCH` ([SemVer](https://semver.org/)), `v` plus `fructus.versionName` in `gradle.properties`, for
example `v0.3.0`. The build derives the version code from it:
`2030000000 + MAJOR*1000000 + MINOR*1000 + PATCH`, so 0.3.0 is 2030003000. MINOR and PATCH go up to 999, the code
up to 2100000000; pre-release and build suffixes are refused.

## How it works

Publishing a GitHub release, pre-release or full, starts `.github/workflows/release.yml`. It:

1. fails unless the tag equals `v` plus `fructus.versionName`;
2. decodes the keystore from the repository secrets into the runner's temp folder and builds with
   `make release`, which runs `tools/check-release.sh` against the certificate fingerprint in
   `tools/release-cert-sha256.txt`: a wrong or debug key fails the build;
3. removes the keystore, then a second job, the only one that may write, attaches
   `fructus-VERSION.apk` and `fructus-VERSION.apk.sha256` to the release.

To run it again for an existing release (for example after a failed run), start the workflow
**release** by hand and enter the tag; it replaces the assets.

## Key and secrets

- Repository secrets: `FRUCTUS_KEYSTORE_BASE64` (PKCS12 keystore, base64), `FRUCTUS_KEYSTORE_PASSWORD`,
  `FRUCTUS_KEY_PASSWORD`, `FRUCTUS_KEY_ALIAS` (`fructus`).
- The backup of the keystore is held by the owner offline. Losing the key means users must
  uninstall before they can update, and lose their drafts.
- The certificate SHA-256 is published. Compare it with `apksigner verify --print-certs`:

  ```text
  CE:25:F2:19:27:0F:D3:DC:3A:E9:B3:3C:20:8A:B6:3D:C4:AF:A9:11:25:3F:F7:84:2E:C6:BA:FD:80:40:95:2E
  ```

- Changing the key changes this value and breaks updates for everyone: do not.

## Test release

Use it for every new version first, so you see the asset and the update path before anyone else does.

1. On `master`, run `make check` and walk through [device-checks.md](device-checks.md) with a debug or
   smoke build.
2. Set `fructus.versionName` to `MAJOR.MINOR.PATCH` in `gradle.properties` and give the top block of
   `CHANGELOG.md` that version and date. Commit and push to `master`.
3. Create the pre-release; this creates the tag on the pushed commit and starts the workflow:

   ```sh
   gh release create vMAJOR.MINOR.PATCH --target master --prerelease --title MAJOR.MINOR.PATCH --notes-file notes.md
   gh run list -R Weegee/fructus -w release.yml -L 1
   ```

   `notes.md` holds the CHANGELOG block of this version. Repeat the second command until the run
   shows `completed` and `success` (about 10 minutes).
4. Check the assets and the fingerprint:

   ```sh
   gh release download vMAJOR.MINOR.PATCH -R Weegee/fructus -p 'fructus-*' -D check
   (cd check && sha256sum -c fructus-*.apk.sha256)
   "$ANDROID_HOME"/build-tools/*/apksigner verify --print-certs check/fructus-*.apk | grep 'SHA-256'
   ```

   The digest must equal the published fingerprint, without colons and in lower case.
5. Install the APK over the previous version (through Obtainium, see below) and try it on the phone.

## Full release

Same as the test release, without `--prerelease`, after the field test went well. Use a new
version number: a tag is not reused. If the test release is the one to ship, edit it instead:
`gh release edit vMAJOR.MINOR.PATCH --prerelease=false`. The workflow does not run again, and the APK
stays the tested one.

## Without GitHub's machines

The same workflow can run on a machine of the owner with `p94-runner` (package `p94-client`), each job in a throwaway
VM; the keys stay repository secrets. The repository is public, so `p94-runner` refuses a run unless all of this holds:

- the owner started it, by publishing the release or by starting **release** by hand;
- its workflow is `release.yml` and its commit is on `master`;
- every workflow of outside contributors waits for approval. Set this once:

```sh
gh api -X PUT repos/Weegee/fructus/actions/permissions/fork-pr-contributor-approval -f approval_policy=all_external_contributors
```

A start by hand builds the tag you enter, which `p94-runner` does not see: enter only a tag of a commit on `master`.

Set the variable before step 3, then work on the run; delete the variable to go back.

```sh
gh variable set P94_RUNNER -R Weegee/fructus --body on
p94-runner run Weegee/fructus RUN
gh variable delete P94_RUNNER -R Weegee/fructus
```

## Obtainium

The badge in the README adds the app with these settings through an Obtainium app link
(`https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/<URL-encoded JSON>`; the JSON holds `id`, `url`,
`author`, `name` and `additionalSettings` as a JSON string). By hand: add the source
`https://github.com/Weegee/fructus`, then set in the app's settings:

- **Include prereleases**: on for test builds, off for the full release. The badge link sets
  `"includePrereleases":true`; set it to `false` in the README link with the first full release.
- **Filter links by regex**: `fructus-.*\.apk$` (`apkFilterRegEx`), so the checksum file is ignored.
- The version comes from the tag; no extra pattern is set.

Checked in the source of Obtainium 1.7.6 (`lib/app_sources/github.dart`, `assets/translations/en.json`): both setting
names and keys. Its version comparison (`lib/services/version_service.dart`) shows a higher `vMAJOR.MINOR.PATCH`
as an update. It reads 0.3.0 as older than the date-based 20261216.01, and "Hide downgrades as updates", on by default,
then hides it: no update badge. The **Update** button on the app's page stays active (`lib/pages/app.dart`), so one
tap there moves an installed copy to the new scheme. Not tried on a phone.

## When the release build breaks

R8 removes what only reflection reaches. `app/proguard-rules.pro` keeps the EXIF tag constants
that `Codec` reads by name and the native codec class; a new reflection use needs a rule there.
`PrivacyGuardsTest` fails if the rules go missing.
