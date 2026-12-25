# Privacy Policy — Ansible Companion

**Effective date:** 2026-10-19

Ansible Companion is a Gap Hunter Labs plugin for IntelliJ Platform IDEs.
This policy is short because the plugin's design makes it short: there
is nothing to disclose beyond what's below.

## What this plugin collects

**Nothing.** Ansible Companion does not collect, transmit, or sell
any data: no source code, no file contents, no usage analytics, no
telemetry, no crash reports, no personally identifiable information.

## What it keeps on your machine

To decide when to show its one-time rating prompt, the plugin keeps two values
in the IDE's own settings on your computer: how many times you have encrypted
or decrypted with Ansible Vault successfully, and whether you have answered
the prompt. Neither is ever sent anywhere.

The plugin also keeps the date it first ran in your IDE (version 2026.6.0 or
later). It uses that date only to know whether this installation keeps the
ansible-core 2.20 migration check without a license, and never sends it
anywhere.

## Network access

**None.** Ansible Companion makes zero network calls during normal
operation. Every check, detection, and analysis it performs runs
entirely in-process, inside your IDE, against the code already open in
your editor. Nothing you write, open, or edit is ever sent anywhere.

The one narrow exception: this plugin includes an optional paid Pro
tier. The IDE's built-in `LicensingFacade` may validate a purchased
license locally against JetBrains' own licensing infrastructure — the
same mechanism every commercial JetBrains-ecosystem plugin uses,
entirely separate from and unrelated to the plugin's actual
detection/analysis logic, which still never leaves your machine.

## Third parties

None. Ansible Companion has no third-party SDKs, no analytics libraries,
no ad networks, no external dependencies that phone home.

## Changes to this policy

If this ever changes, this file will be updated and the change will be
noted in the plugin's `CHANGELOG.md`.

## Contact

Questions about this policy: **contact@gaphunterlabs.com**
