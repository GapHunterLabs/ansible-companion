# Privacy Policy: Ansible Companion

**Effective date:** 2026-12-29

Ansible Companion is a Gap Hunter Labs plugin for IntelliJ Platform IDEs.
This policy is short because the plugin's design makes it short: there
is nothing to disclose beyond what's below.

## What this plugin collects

**Nothing.** Ansible Companion does not collect, transmit, or sell
any data: no source code, no file contents, no usage analytics, no
telemetry, no personally identifiable information. The plugin sends no
crash reports itself; the IDE can, as described under Error reports.

## What it keeps on your machine

To decide when to show its one-time rating prompt, the plugin keeps two values
in the IDE's own settings on your computer: how many times you have encrypted
or decrypted with Ansible Vault successfully, and whether you have answered
the prompt. Neither is ever sent anywhere.

The plugin also keeps the date it first ran in your IDE (version 2026.6.0 or
later). It uses that date only to know whether this installation keeps the
ansible-core 2.20 migration check without a license, and never sends it
anywhere.

## Error reports

Ansible Companion registers the IDE's standard JetBrains Marketplace error
reporter. The plugin itself sends nothing. When the IDE attributes an exception
or a UI freeze to this plugin, the IDE can send a report to JetBrains
Marketplace, where I can read it:

- It is sent when you choose to send it from the IDE's error dialog. IDE
  versions that offer automatic error reporting can also send it on their own
  if you have turned that on in the IDE settings.
- The IDE builds the report. It carries the error message and stack trace (for
  a freeze, the thread dumps the IDE attaches), the IDE, Java and operating
  system versions, this plugin's name and version, the last IDE action you ran,
  an identifier of your IDE installation, and anything you write in the dialog.
- It doesn't carry your JetBrains Account: the login it sends is a fixed
  anonymous one, and the IDE adds the account's e-mail only when it is a
  @jetbrains.com address.
- It is handled under JetBrains' privacy policy and the JetBrains Marketplace
  terms. I use these reports only to fix the plugin.

## Network access

**None from the plugin.** Error reports, when they are sent, are sent by the
IDE (see Error reports above). Ansible Companion makes zero network calls
during normal operation. Every check, detection, and analysis it performs runs
entirely in-process, inside your IDE, against the code already open in
your editor. Nothing you write, open, or edit is ever sent anywhere.

The one narrow exception: this plugin includes an optional paid Pro
tier. The IDE's built-in `LicensingFacade` may validate a purchased
license locally against JetBrains' own licensing infrastructure. That is
the same mechanism every commercial JetBrains-ecosystem plugin uses,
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
