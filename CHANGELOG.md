# Changelog

All notable changes to softkeystore (module, `softkeystore` command and companion app) are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

A release is made by bumping `version.properties` and adding a section with the
same version below; the push to `main` tags and publishes it.

## [Unreleased]

### Added

- Software KeyMint injected into keystore2: new keys of the apps you pick are created in software and can be backed up with the app.
- `softkeystore` command to export and import keys and the identity.
- Companion app to pick apps, see key counts and export or import the identity.
- Updates through the root manager (`updateJson`).
- The companion app shows when the software keystore cannot start, with the reason.

### Fixed

- The software keystore could not create its identity on a phone that had none, so every new key silently went to the hardware keystore.
