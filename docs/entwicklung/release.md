# Make a release

A release is a signed APK on a GitHub release. The tag is `vYYYYMMDD.NN`, the same digits as
`fructus.versionName` in `gradle.properties`; the version code is those digits without the dot.

The signing key is not in this repository and not created yet. Until the decisions below are
made, nothing here can be run to the end.

## Decisions before the first release

1. **Where the keystore lives.** It must stay off the repository and off GitHub. Suggestion: a
   file in an encrypted folder on one machine, for example `~/.config/fructus/release.jks`.
2. **Where its backup lives.** Losing the key means users cannot update; they must uninstall
   first and lose their drafts. Suggestion: two encrypted copies on different media.
3. **How the passwords are handled.** The build reads them from environment variables, never
   from a file in the repository. Suggestion: the password manager, pasted into the shell for
   the one build.
4. **Where the release is signed.** Locally is simplest and keeps the key off GitHub. A CI job
   would need the keystore as a repository secret; it makes releases reproducible but puts the
   key with GitHub.
5. **Whether the certificate fingerprint is published.** Suggestion: yes, in the release
   notes, so people can compare it with `apksigner verify --print-certs`.

## Create the key (once, by hand)

```sh
keytool -genkeypair -v -keystore ~/.config/fructus/release.jks -alias fructus \
  -keyalg EC -groupname secp256r1 -validity 10000
```

Write down the alias and both passwords where decision 3 says. Then do decision 2.

## Release steps

1. On `master`, run `make check`: build, tests and lint must be green.
2. Set `fructus.versionName` in `gradle.properties`, give the top block of `CHANGELOG.md` that
   version and date, and commit.
3. Build the release APK; R8 shrinks it:

   ```sh
   FRUCTUS_KEYSTORE=~/.config/fructus/release.jks FRUCTUS_KEY_ALIAS=fructus \
   FRUCTUS_KEYSTORE_PASSWORD=... FRUCTUS_KEY_PASSWORD=... make release
   ```

   `make release` ends with the checks of step 4. Without `FRUCTUS_KEYSTORE` the APK is unsigned;
   `-Pfructus.debugSignRelease=true` signs it with the debug key for a smoke test only.
4. Check the APK (`make release` does the first two):
   - `tools/check-manifest.sh app/build/outputs/apk/release/app-release.apk`: no network or
     storage permission.
   - `apksigner verify --print-certs` shows your certificate, not the debug one.
   - `aapt2 dump badging` shows the new `versionName` and `versionCode`.
5. Install the APK on the phone and walk through the device steps in
   [device-checks.md](device-checks.md). R8 can break what the JVM tests cannot see.
6. Copy the APK to `fructus-VERSION.apk`, tag, and publish:

   ```sh
   git tag -s vVERSION -m "Fructus VERSION"
   git push origin master vVERSION
   gh release create vVERSION fructus-VERSION.apk --title VERSION --notes-file notes.md
   ```

   The notes are the CHANGELOG block of this version and, when decision 5 is yes, the SHA-256
   fingerprint of the certificate.
7. Open the release page, download the APK again and install it over the previous version.

## Obtainium

Obtainium reads GitHub releases, so nothing is configured in the repository. What it needs:

- one APK per release, named `fructus-VERSION.apk`, as an asset of a release (not a pre-release);
- a tag that sorts by date, which `vYYYYMMDD.NN` does;
- the same signing key for every release, or Android refuses the update.

UNVERIFIED: that Obtainium accepts the tag format without a regex; check once with a real
release and add the app as `https://github.com/Weegee/fructus`.

## When the release build breaks

R8 removes what only reflection reaches. `app/proguard-rules.pro` keeps the EXIF tag constants
that `Codec` reads by name and the native codec class; a new reflection use needs a rule there.
`PrivacyGuardsTest` fails if the rules go missing.
