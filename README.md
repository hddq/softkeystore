# SoftKeystore

[![Downloads](https://img.shields.io/github/downloads/hddq/softkeystore/total)](https://github.com/hddq/softkeystore/releases)

A software stand-in for your phone's secure keystore, so apps that lock their data to your phone can be backed up and restored on another one.

SoftKeystore is a free, open-source root module for Android 12 and newer. You pick the apps; their keys are then kept in software, where your backup can reach them.

> **Experimental.** SoftKeystore is new and has been tested on a few phones only. Keep another way back into your important accounts.

## 🔑 Why

Many apps encrypt what they store on your phone, such as logins, saved passwords and settings, with keys kept in the phone's secure hardware (the Android Keystore). Those keys can never leave the phone. That's great for security, but it means a backup can't bring them along.

So when you restore such an app on a new phone, or after a clean flash, its data is there but can't be read. The app comes back logged out or with its saved passwords gone, and sometimes it doesn't start at all until you clear its data.

Some examples:

- **DuckDuckGo** and other web browsers lose their saved passwords.
- **Bitwarden** and many other apps log you out.
- **Navic** forgets your server login.

## ✨ What it does

- For the apps you turn on, new keys are created in software instead of the secure hardware.
- All those keys are protected by one small file, your **identity**. Back it up once, and the keys work on any phone that has it, across ROMs and Android versions.
- Back up each app's keys together with its data, and the app comes back exactly as it was: logged in, passwords and all.
- Apps you don't turn on, and keys that need your fingerprint or screen lock, stay in the secure hardware as before.

## ⚠️ The trade-off

Keys kept in software are less protected than keys in the secure hardware. Read this before turning an app on:

- **Root can read them.** Any app or tool you grant root to could copy the identity, and with it open the data of every app you turned on.
- **Your backup can open them.** Once the identity is in your backup, anyone who gets that backup and its password can open the data of those apps.
- **Pick apps where getting your data back matters more** than hardware-level protection. Banking apps and similar are usually better left off; logging in again is easy.

## 📥 Install

**Requirements:** a rooted phone, Android 12 or newer, arm64 or x86_64. Tested with [Magisk](https://github.com/topjohnwu/Magisk); KernelSU and other root managers should work too.

1. Download the latest `softkeystore-*.zip` from [Releases](https://github.com/hddq/softkeystore/releases).
2. Install it in your root manager (in Magisk: Modules → Install from storage), then reboot.
3. Grant superuser access to the **SoftKeystore** app, which the module installs for you.
4. Open the SoftKeystore app and turn on the apps you want to back up. Turn an app on **before** you log in to it: only keys it creates from then on are kept in software.

Updates appear in your root manager like for any other module.

## 💾 Backing up

### With Restoid

[Restoid](https://github.com/hddq/restoid) backs up and restores everything for you: the identity, each app's keys and its data, in the right order. Turn on **Software-backed Android Keystore** for your apps and back up the **SoftKeystore identity**, then restore both on the new phone.

### With any other backup app

SoftKeystore works with any backup app, as long as you move the identity and the keys yourself. You can do this in the SoftKeystore app, no command line needed: **Export identity** and **Import identity** are under **Identity**, and **Export all keys** and **Import keys** are under **Keys** (each app also has its own **Export keys** and **Import keys**). Follow the same order as below.

Or, in a root shell (`su`):

**On the old phone**

```sh
softkeystore identity export /sdcard/identity        # once
softkeystore export /sdcard/keys.json com.example.app # for each app, or --all
```

Then back up the apps with your backup app, and keep both files somewhere safe.

**On the new phone**, with SoftKeystore installed:

1. Import the identity **before you turn on or use any app** in SoftKeystore:
   ```sh
   softkeystore identity import /sdcard/identity
   ```
2. For each app: install it, but don't open it.
3. Import its keys, then restore its data with your backup app:
   ```sh
   softkeystore import /sdcard/keys.json com.example.app
   ```
4. Turn the app on in SoftKeystore, so its future keys stay backupable too.

Some apps also tie their data to their Android ID (SSAID) and need it restored as well. Swift Backup and Restoid can restore it; as far as I know, Neo Backup can't.

## 🔧 Troubleshooting

- **A restored app doesn't start or keeps crashing.** Its keys didn't come along. Clear the app's data and set it up again.
- **Fingerprint unlock is off after a restore, or can't be turned on.** Fingerprint keys can't be kept in software, so they don't come back with a restore. Turn the app off in SoftKeystore, so its new keys go to the secure hardware, then unlock the app another way (PIN or master password) and turn fingerprint unlock on again. If the app still refuses, reboot the phone and try again. The keys the app already has in software keep working and are still backed up.
- **The app says "Software keystore failed".** Keys can't be kept in software right now, so new keys go to the secure hardware. The message says why; please [open an issue](https://github.com/hddq/softkeystore/issues) with it.
- **The identity import is refused.** The phone already has software keys made with another identity. Clear the data of the apps that have software keys (the SoftKeystore app lists them), then import again.

## 🛑 Before you remove the module

Removing or disabling SoftKeystore makes every software key unreadable, so the apps you turned on lose what those keys protect. Turn those apps off first, then clear their data and set them up again: Android deletes an app's keys with its data, and the new ones go to the secure hardware.

## 📜 License

This project is licensed under the **GNU General Public License v3.0 or later**. See the `LICENSE` file for details. Third-party code in `third_party/` keeps its own licenses; see [third_party/UPSTREAM.md](third_party/UPSTREAM.md).
