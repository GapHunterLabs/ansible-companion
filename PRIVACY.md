# Privacy Policy: Ansible Companion

**Effective date:** 2026-12-30

Ansible Companion is a Gap Hunter Labs plugin for IntelliJ Platform IDEs.
This policy is short because the plugin's design makes it short: there
is nothing to disclose beyond what's below.

## What this plugin collects

**The plugin itself collects and sends nothing.** Ansible Companion has no
telemetry of its own: it doesn't collect, transmit, or sell source code, file
contents, usage analytics, or personally identifiable information. The plugin
sends no crash reports itself; the IDE can, through the error reporter this
plugin registers, as described under Error reports.

## What it keeps on your machine

To decide when to show its one-time rating prompt, the plugin keeps two values
in the IDE's own settings on your computer: how many times you have encrypted
or decrypted with Ansible Vault successfully, and whether you have answered
the prompt. Neither is ever sent anywhere.

The plugin also keeps the date it first ran in your IDE (version 2026.6.0 or
later). It uses that date only to know whether this installation keeps the
ansible-core 2.20 migration check without a license, and never sends it
anywhere.

Without a license, the first time a project uses a deprecated fact variable, a
"Try Pro" notice says that the migration check exists. To show it once, the
plugin keeps the plugin version that showed it in that project's own IDE
settings. It never sends that anywhere either.

## Error reports

Ansible Companion registers the IDE's standard JetBrains Marketplace error
reporter. The plugin itself sends nothing. When the IDE attributes an exception
or a UI freeze to this plugin, the IDE can send a report to JetBrains
Marketplace, where I can read it:

- It is sent when you choose to send it from the IDE's error dialog.
- IDE versions with automatic error reporting also send it on their own,
  without the dialog. In IntelliJ IDEA 2026.3.2 automatic error reporting is
  on by default until you turn it off, and this plugin's reports take that
  path because the plugin registers this reporter. IntelliJ IDEA 2024.3 and
  2025.2 have no automatic error reporting. I checked those three versions of
  IntelliJ IDEA; the versions between them, other JetBrains IDEs, or a later
  change of the default by JetBrains may behave differently.
- The IDE builds the report. It carries:
  - the error message and stack trace (for a freeze, the thread dumps the IDE
    attaches);
  - the IDE's name, version and build, its update channel, and the builds you
    chose to skip;
  - the Java version and vendor, and the operating system: its name, plus its
    version and CPU architecture in 2025.2 and 2026.3.2, and the CPU count in
    2026.3.2;
  - this plugin's id, name and version, and the last IDE action you ran;
  - an identifier of your IDE installation;
  - in 2026.3.2, the IDs of the plugins you installed that the IDE doesn't
    bundle (the ones it treats as safe to report), and whether the report was
    sent automatically;
  - any attachment you tick in the dialog, which can hold the full text of a
    file you have open;
  - anything you write in the dialog.
- When IntelliJ IDEA 2026.3.2 sends a report on its own, a stable build leaves
  attachments out, except those of a freeze; an EAP build doesn't.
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
your editor, and the plugin itself sends none of it anywhere. An error report
is the one way part of it can leave your machine: the stack trace or thread
dump the IDE puts in a report can include file paths, and an error message
can include a fragment of the text the IDE was working on, when the exception
the IDE reports quotes it. An attachment of a report can also take the text of
a file you have open off your machine. That comes from the IDE's error report,
not from telemetry of the plugin.

The one narrow exception: this plugin includes an optional paid Pro
tier. The IDE's built-in `LicensingFacade` may validate a purchased
license locally against JetBrains' own licensing infrastructure. That is
the same mechanism every commercial JetBrains-ecosystem plugin uses,
entirely separate from and unrelated to the plugin's actual
detection/analysis logic, which still never leaves your machine.

## Third parties

The plugin itself uses no third-party service: no third-party SDKs, no
analytics libraries, no ad networks, no external dependencies that phone
home.

Error reports are separate: the IDE, not the plugin, sends them to JetBrains
Marketplace, and JetBrains handles them under its privacy policy (see Error
reports). A Pro license check also goes through the IDE and JetBrains (see
Network access).

## Changes to this policy

If this ever changes, this file will be updated and the change will be
noted in the plugin's `CHANGELOG.md`.

## Contact

Questions about this policy: **contact@gaphunterlabs.com**
