# GitNconnect — Source Audit & Android Build Plan

**Project:** GitNconnect  
**Base project:** `ViscousPot/GitSync`  
**Upstream license:** GNU GPL-3.0  
**Target:** Android only  
**Product rules:** All app features free; no ads; no subscriptions; modern interface; local AI plus optional API providers.

## 1. Repository inspection snapshot

Inspected the upstream `main` branch at commit:

`0cd3c812e24b8417225d1e77d00ffed17a7601d0`

Repository inventory:
- 828 total tree entries
- 637 files
- 191 Dart files
- 16 Rust files
- 10 Kotlin files
- 126 YAML files
- 10 localization ARB files

The repository is a Flutter application with a Rust Git engine connected through `flutter_rust_bridge`. The Android project includes Kotlin services, an Accessibility Service, Quick Settings tiles, home-screen widgets and background-service integration.

Important source areas reviewed:
- `pubspec.yaml` and `pubspec.lock`
- `lib/main.dart`
- `lib/api/manager/premium_manager.dart`
- `lib/api/manager/git_manager.dart`
- `lib/api/manager/storage.dart`
- `lib/api/manager/repo_manager.dart`
- `lib/api/manager/auth/git_provider_manager.dart`
- `lib/api/ai_provider_validator.dart`
- `lib/api/ai_stream_client.dart`
- `lib/api/ai_completion_service.dart`
- `lib/ui/page/unlock_premium.dart`
- `lib/ui/page/global_settings_main.dart`
- `lib/ui/page/onboarding_setup.dart`
- `lib/ui/page/ai_features_page.dart`
- `lib/api/helper.dart`
- `rust/Cargo.toml`
- `rust/src/api/git_manager.rs`
- `android/app/build.gradle`
- `android/app/src/main/AndroidManifest.xml`
- `.github/workflows/generate-apk-release.yml`

This is a whole-tree inventory plus a focused source audit of the key app, entitlement, Git, AI and Android build paths. It is not yet a line-by-line audit of every file in the 637-file repository.

## 2. Existing architecture

### Flutter / Dart
Owns the UI, repository/container settings, authentication flows, provider integrations, AI features, local storage, background-sync orchestration and Android platform integration.

### Rust
`rust/Cargo.toml` uses:
- `git2` / libgit2
- `flutter_rust_bridge = 2.12.0`
- `ssh-key`
- `osshkeys`
- `libssh2-sys`
- Tokio and supporting crates

The Rust crate builds as Android native libraries and exposes Git operations to Dart.

### Android
The Android app has Kotlin implementations for:
- Main activity
- Background Git service
- Optional app-open/app-close Accessibility Service
- Quick Settings sync tiles
- Home-screen sync widgets

## 3. Findings that affect the free/no-ads requirement

### Entitlements and repository deletion risk
`lib/api/manager/premium_manager.dart` checks GitHub sponsor status and contains `cullNonPremium()`. That method removes extra repository containers when premium status is false. `lib/main.dart` calls it during startup and when premium status changes.

**Required change:** remove this destructive entitlement behaviour before enabling unlimited repositories. Existing user repositories and settings must never be deleted because of an entitlement check.

Premium gates also appear in:
- `lib/main.dart`
- `lib/api/helper.dart`
- `lib/ui/page/global_settings_main.dart`
- `lib/ui/page/onboarding_setup.dart`
- `lib/providers/riverpod_providers.dart`
- `lib/ui/page/unlock_premium.dart`

**Required change:** replace the sponsor/premium concept with a local feature-access policy that grants all implemented app features. Remove purchase/sponsor screens and onboarding detours. Keep contribution links only as clearly optional donations, never as feature gates.

### Ads and billing dependencies
The inspected `pubspec.yaml` and `pubspec.lock` do not contain common ad or purchase SDK packages such as `google_mobile_ads`, `in_app_purchase`, `purchases_flutter` or AdMob packages.

**Required change:** keep the dependency graph free of ad SDKs, analytics-based advertising and billing SDKs. Add a CI check that fails if an advertising or in-app-purchase dependency is introduced.

### Git LFS and git-crypt
The public source contains UI copy describing Git LFS and git-crypt as store-only features. The inspected Rust Git engine uses libgit2 and does not show an LFS transfer client or a git-crypt clean/smudge filter implementation. The Dart `hasGitFilters()` check only looks for filter declarations in `.gitattributes`; that check alone does not implement those filters.

**Required change:** do not simply remove the paywall and claim these features work. Implement and test them as separate engineering tasks:
- Git LFS: pointer-file handling, LFS batch API, authenticated object download/upload, clean/smudge integration, retries, progress, and storage/error handling.
- git-crypt: compatible encryption/decryption filters, key import/export, key validation, lock/unlock state, and interoperability tests against repositories created by upstream git-crypt.

Until these pass interoperability tests, label them as “in development” rather than exposing non-working controls.

### AI
Existing AI code supports Anthropic, OpenAI, Google and an OpenAI-compatible self-hosted endpoint. It already has streaming, model selection and repository tools.

**Required change:** retain the BYO-key/API integrations and add a genuine on-device inference path. A practical implementation is a llama.cpp-based Android native runtime with GGUF model management. Also support connecting to a local OpenAI-compatible endpoint (for example, a model server running on the phone or local network). No hosted AI service or paid AI plan will be bundled.

Cloud-provider API usage may still cost the user money under that provider’s own pricing; the app itself will not charge for AI features.

## 4. Planned source changes

### A. Product identity
- Rename Flutter package metadata to `gitnconnect`.
- Change Android `applicationId` and namespace to a unique GitNconnect ID, proposed: `app.gitnconnect.mobile`.
- Change launcher label, icons, notification labels, widget labels, accessibility-service labels and app metadata.
- Change the OAuth callback scheme from `gitsync://auth` to `gitnconnect://auth`.
- Replace remaining visible GitSync branding while retaining required upstream copyright and GPL notices.

### B. Entitlement removal
- Remove `UnlockPremium` routes and onboarding premium screens.
- Remove GitHub sponsor verification and sponsor-token storage.
- Remove all premium gates for multiple repositories and import/restore.
- Remove `cullNonPremium()` and all calls to it; never delete user data due to access status.
- Add regression tests proving that multiple repository containers survive startup, settings import and app upgrades.

### C. Feature completion
- Preserve and regression-test all existing working Git operations, authentication methods, sync triggers, editor, diffs, branches, remotes, provider integrations and AI tools.
- Implement Git LFS and git-crypt as real features rather than paywall bypasses.
- Keep optional submodule support available without a sponsor check.
- Review permissions and make Accessibility-based app-open/app-close sync explicitly optional; scheduled, widget and Quick Settings sync must remain usable without it.

### D. Modern Android UI
- Move to a Material 3 design system with consistent color, typography, spacing and component tokens.
- Redesign navigation, repository switcher, sync status, file explorer, commit history, settings and AI screens.
- Preserve established workflows and accessibility semantics; redesign must not regress Git operations.

### E. AI: local + API
- Keep OpenAI, Anthropic, Google and compatible self-hosted providers.
- Add a local-model provider and local model download/import management.
- Run local inference on-device through an Android-compatible llama.cpp integration.
- Add model-size and memory guidance, cancellation, streaming, context limits and clear device-resource warnings.
- Keep AI opt-in and make it possible to disable all AI functionality.

### F. Android-only packaging
- Initially build Android APKs only.
- Remove iOS-only build/release steps after confirming no shared Dart code depends on them.
- Keep ABI support for `arm64-v8a`, `armeabi-v7a` and `x86_64`; prioritize `arm64-v8a` for the first device build.
- Set the new application ID and OAuth callback consistently across Gradle, manifest and provider configuration.

## 5. Build environment found in upstream

Pinned upstream versions/configuration:
- Flutter: 3.35.2 (`.fvmrc`)
- Dart SDK constraint: 3.9.0
- Rust toolchain in release workflow: 1.88.0
- `flutter_rust_bridge_codegen`: 2.12.0
- Java/JDK: 21
- Android NDK: upstream Gradle pins `29.0.13113456`; release workflow currently uses `r29-beta4`. These must be aligned to one tested NDK revision in GitNconnect CI.
- Android minimum SDK: 21 in the manifest / Flutter default configuration

## 6. Reproducible Android build plan

1. Fork or copy the upstream source into a GitNconnect-owned repository; do not push changes to the original upstream.
2. Pin the chosen upstream commit and create a `gitnconnect` development branch.
3. Install Flutter 3.35.2, Rust 1.88.0, JDK 21 and the selected Android NDK.
4. Run `flutter pub get`.
5. Install `flutter_rust_bridge_codegen` 2.12.0 and regenerate bindings after Rust API changes.
6. Run Dart formatting, `flutter analyze`, Dart unit tests and Rust tests.
7. Build the first Android debug APK to validate package renaming and native Rust loading.
8. Build release APKs per ABI:
   - `flutter build apk --release --split-per-abi --target-platform android-arm64`
   - `flutter build apk --release --split-per-abi --target-platform android-arm`
   - `flutter build apk --release --split-per-abi --target-platform android-x64`
9. Sign release APKs using a new GitNconnect keystore. Never commit keystore files or passwords.
10. Install and test on a physical Android device; verify clone/fetch/pull/stage/commit/push, branches, remotes, merge conflicts, background sync, widgets, OAuth, file editing and AI.
11. Add Git LFS and git-crypt interoperability suites before marking those features complete.
12. Publish source, GPL notices, third-party notices, checksums and APK artifacts together.

## 7. Required secrets and external services

The app can be built without OAuth client credentials, but provider OAuth sign-in will not work until app-specific credentials and callback registrations are configured.

Required before a full OAuth release:
- GitHub OAuth app/client configuration for `gitnconnect://auth`
- GitLab OAuth configuration
- Gitea OAuth configuration where applicable

Do not hard-code private client secrets or user API keys into the source. Use a secure local store for user tokens and keys. For public OAuth clients, prefer an authorization-code flow with PKCE and avoid embedding confidential secrets in the APK.

## 8. Acceptance criteria

A release is not “complete” until all of these are true:

- No advertisements or ad SDKs.
- No subscriptions, paid tiers, feature locks or purchase SDKs.
- Multiple repositories work and remain intact across restart and restore.
- All advertised Git operations work against real remotes.
- Authentication works with HTTPS/token and SSH; OAuth works after credentials are configured.
- Background sync works under Android battery/background restrictions and reports failures clearly.
- Git LFS and git-crypt pass interoperability tests, or are not advertised as supported yet.
- Local AI works without internet after model download; API providers remain optional.
- No credentials are logged or committed.
- GPL-3.0 source and notices are distributed with the app.

## 9. Current execution status

Completed:
- Full repository tree inventory at the pinned commit.
- Focused review of the core Flutter, Rust, Android, entitlement, AI and build files.
- Identified premium gates and a data-loss risk in `cullNonPremium()`.
- Confirmed no common ad or billing SDK dependency in the current Flutter lockfile.
- Identified that Git LFS and git-crypt require implementation/verification beyond simply removing premium gates.
- Prepared the source-change map and Android build sequence.

Not yet completed:
- No fork or GitNconnect repository has been created.
- No upstream source files have been modified.
- No APK has been built or tested.

The next execution step is to create a GitNconnect-owned fork/repository and apply the changes on a separate branch.
