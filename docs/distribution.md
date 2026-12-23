# Distribution checklist

## GitHub

Publish the contents of this project at the repository root. Keep the Gradle wrapper executable and include the native source, license files, privacy policy, store metadata and build instructions. Keep Classic migration files in the release assets. Never commit private signing materials. Enable private vulnerability reporting and review pull requests before merging. The Android workflow runs with read-only access and does not publish or sign anything.

Use a clean checkout on Linux. Run the README checks, inspect the manifest and permissions and verify the release on Android hardware with a test proxy. Tag the reviewed commit as v1.5.0. Publish only the matching release APK, source and SHA-256 checksums. Provide the certificate fingerprint. Verify the final signed file with apksigner verify --verbose --print-certs. Use the same private key for subsequent direct releases.

## F-Droid

This is an upstream project, not an accepted F-Droid listing. Use a public source URL and a permanent tag with a matching application ID, version name and code. Check the current [inclusion policy](https://f-droid.org/docs/Inclusion_Policy/) and [submission guide](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/). The application is a general proxy client. It needs no operator account. Disclose the optional time-zone service and DNS choices to reviewers. The app does not download code or install updates.

Use the tagged commit hash to replace COMMIT_SHA in org.tunnelfinch.android.yml.in, then put the result in fdroiddata/metadata/org.tunnelfinch.android.yml. Verify the category, SDK, NDK and update detection against the current fdroiddata environment. Titles, descriptions, release notes and screenshots live in fastlane/metadata/android/en-US.

In an isolated fdroiddata checkout with fdroidserver installed, run these checks and inspect any findings before submitting.

```sh
fdroid rewritemeta org.tunnelfinch.android
fdroid lint org.tunnelfinch.android
fdroid scanner --exit-code org.tunnelfinch.android
fdroid build --server --test org.tunnelfinch.android:9
```

Scan the resulting APK with fdroid scanner --exit-code followed by its path. Do not add scanner exclusions for binaries. The NDK task compiles native/ during preBuild. No private dependencies, credentials or downloaded tunnel binaries are needed. A normal F-Droid build is signed by F-Droid and cannot update a differently signed direct install. Back up profiles first. Reproducibility across build environments has not been established.
