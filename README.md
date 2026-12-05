# Vesper Focus

Vesper Focus is an Android focus and app/website blocking application built with Kotlin and Jetpack Compose.

## Releasing

1. Create and push a version tag starting with `v` (for example, `v1.0.1`):
   ```bash
   git tag v1.0.1
   git push origin v1.0.1
   ```
2. The **Build Release APK** GitHub Actions workflow runs unit tests, builds and verifies the signed release APK, and publishes a GitHub Release automatically.
3. Download the signed APK from the repository's **Releases** page.
