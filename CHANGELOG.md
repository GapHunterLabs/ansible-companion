<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# Ansible Companion Changelog

## [Unreleased]

## [2026.7.0] - 2026-12-31

### Added

- **Quick fixes for six of the nine safety checks (Pro).** From a warning's
  quick-fix menu (Alt+Enter), a fix adds `no_log: true` to a task that
  passes a password or loads a vault file, sets `validate_certs: true`,
  quotes a decimal mode as the octal it looks like (`mode: 755` becomes
  `mode: "0755"`) or replaces `state: latest` with `state: present`. A file
  created without a mode offers two to pick from, `"0644"` (everyone can
  read) or `"0600"` (owner only), and `"0755"` or `"0700"` for a directory.
  "Fix all safety findings in this file" applies every fix at once except
  the mode, which stays your choice. Where a fix would have to guess, such
  as a templated `no_log`, a mode with an 8 or a 9, or a quoted `key=value`
  line, none is offered and the warning stays. The same goes for a task that
  updates every package (`name: "*"`), where `state: present` would ask for
  something else. Without a license the fixes are marked "(Pro)" and open
  the license dialog.
- **Project safety report (Pro).** Tools | Ansible Safety Report exports every
  safety finding of the project to one file: Markdown, to read or attach to a
  review, or a SARIF 2.1.0 log for code scanning tools. Each finding comes
  with its file, its line and the message the editor shows, under a summary
  of the nine checks. The report covers the Ansible files under the project
  folder and leaves out excluded folders. The Markdown, the SARIF log and
  the notification name the YAML files that weren't checked because the IDE
  doesn't read them as YAML, such as one over its size limit. Without a
  license the actions are marked "(Pro)" and open the license dialog.
- **Safety baseline (Pro).** Tools | Ansible Safety Report | Save Findings
  as Baseline writes the findings the project has today to
  `.gaphunter-ansible-baseline.json` in the project folder, to commit with
  the playbooks. The report then lists only new findings and says how many
  the baseline accepted and how many accepted ones are gone. A finding is
  matched by its file, its check, its module and its task name, so it stays
  accepted when lines above it move, and becomes new again when the task is
  renamed. A task without a name can't be accepted: its findings stay in the
  report, and saving says how many were left out. The file holds no line and
  no value from a task. Saving again replaces it. A baseline file that isn't
  valid stops the report with a message that names what is wrong. The editor
  still shows every finding. Without a license the action is marked "(Pro)"
  and opens the license dialog.
- **Error reports reach me.** When the IDE shows an error or a freeze that
  comes from this plugin, it can send a report to JetBrains Marketplace,
  where I read it to fix the plugin: from its error dialog, or on its own
  where the IDE's automatic error reporting is on. IntelliJ IDEA 2026.3.2
  turns that on by default until you turn it off. The IDE builds and sends
  the report; the plugin itself still makes no network calls. PRIVACY.md now
  lists what the report carries in each IntelliJ IDEA version I checked, that
  it carries no JetBrains Account, and that its stack trace can include file
  paths. It no longer opens with "Nothing" nor lists no third parties: it
  says the plugin itself collects nothing and uses no third-party service,
  and that the IDE sends these reports to JetBrains Marketplace.

### Changed

- **The nine safety checks are free.** They now warn in the editor without
  a license. The ansible-core 2.20 migration check, module completion,
  Jinja highlighting and role navigation stay in Pro.
- **Without a license, the ansible-core 2.20 migration check now says it
  exists.** The first time a project uses a deprecated fact variable such
  as `ansible_hostname`, one notification says so, once per project and
  plugin version. Without a license the editor still marks nothing.
- **Encrypting asks for the password twice, as ansible-vault does.** A
  typing mistake used to leave a secret no one could open. The dialog says
  so when the two don't match, and the file stays as it was.
- **Ansible Vault 1.2 opens, and a vault ID can be given when encrypting.**
  A vault written with `--vault-id` (`$ANSIBLE_VAULT;1.2;AES256;dev`) used
  to be refused. The encrypt dialog has an optional vault ID, written as a
  1.2 header the way `--encrypt-vault-id` writes it, and a 1.2 value that
  was decrypted offers its vault ID again when it is encrypted again. A
  vault ID with a space, a control character, `;`, `@` or a character
  outside ASCII isn't accepted by this plugin.
- **The Vault actions show only where they can work.** Encrypt shows in
  YAML and plain text files, and in a file of another language (JSON, XML,
  properties) only when the whole file is selected. Decrypt shows in any
  text file, only when the selection touches a vault.
- **Module completion follows ansible-core 2.22.1, the current stable
  release.** `ansible.builtin.mount_facts` and `ansible.builtin.systemd`
  (the name most playbooks use for `systemd_service`) are offered.
  `apt_key` and `apt_repository`, which ansible-core 2.22 deprecates and
  2.25 removes, are still offered for projects on an older Ansible, struck
  through and with a note that names `deb822_repository` instead. The
  descriptions of `meta` and `replace`, which were cut short, now read in
  full.

### Fixed

- **A vault with content that isn't UTF-8 text is left alone.** Decrypting
  one, such as a binary key store, used to replace it with damaged text. It
  is now refused with a message, and the file stays as it was. Encrypting a
  file that already is a vault is refused too: it used to be encrypted
  twice.
- **A value in quotes with an anchor is read as its text.** Encrypting the
  value of `pass: &db "secret"` used to encrypt `db "secret` instead of
  `secret`. The checks, the migration check and role navigation misread
  such a value too: a task with `no_log: &hide "true"` was reported as
  having no `no_log`.
- **The vault password is read the way ansible-vault reads it.** Spaces,
  tabs and line breaks at either end of the password are dropped, when
  encrypting and when decrypting, as ansible-vault does, so a vault made
  here opens with the same password on the command line. A vault an
  earlier version encrypted with such spaces still opens, with a warning
  that ansible-vault can't open it, so it can be encrypted again. A
  password with a character that has no UTF-8 form is refused, where it
  used to be encrypted with a `?` in its place.
- **A license shows as soon as the IDE confirms it.** While the IDE starts,
  its license service may not answer yet, and that answer used to be kept
  for a minute. It is no longer kept, and when the answer changes the open
  files are highlighted again, so Jinja highlighting and the migration
  check appear without reopening a file. A fix, a report or a baseline run
  right after a purchase works, and the "(Pro)" marks go away at once.
- **The license is asked at most once a minute by what runs often.**
  Completion, the migration check and role navigation asked it on every
  popup, every highlighting pass and every Ctrl+Click in any file. They now
  share one answer with Jinja highlighting, and navigation asks only on a
  role reference in YAML.
- **A Jinja2 expression over several lines of one value is one
  expression.** In a `|` or `>` block, or a plain value that wraps, an expression,
  a statement or a `raw` block closed on a later line was reported as
  unterminated on its first line. It is now highlighted as one.
- **A Jinja2 expression with a dictionary inside another is read to its
  end.** The first `}}` of `{{ base | combine({'a': {'b': 1}}) }}` closes two
  dictionaries, not the expression, and the last one used to be reported as
  an unexpected `}}`.
- **A long YAML file is no longer read again for every item.** Whether a
  file is Ansible was decided by copying its whole text for each YAML item
  the checks visited. It is now decided once per change to the file, and
  again after a rename or a move.
- **YAML anchors, aliases and merge keys are read the way Ansible reads
  them.** Arguments shared with an alias (`copy: *shared`) or merged in
  with `<<: *defaults` are checked, and a task can take `no_log` from a
  merge, also on a block. A key written on the task wins over a merged
  one, and in a merge list the earlier mapping wins. A file created with
  its mode in an anchor is no longer reported as having no mode. Where an
  alias or a merge can't be read, such as an alias with no anchor before
  it, a check that warns about something missing says nothing. No quick fix
  is offered on an alias. A fix on the task that defines the shared value
  also changes the tasks that share it. Of a key written twice in a task,
  the last one counts, as in Ansible.
- **The migration check reads debug's `var`.** `var: ansible_distribution`
  in a `debug` task is an expression without braces, and is now reported
  like a `when:` condition. `ansible_loadavg` is now reported too.
  `ansible_local` is still left alone: ansible-core keeps setting it when
  facts aren't injected.
- **`group_vars` and `host_vars` are Ansible files wherever they sit.**
  They were recognised only below a `playbooks` folder. A file right inside
  one, or in its folder per group or host, is now checked next to any
  inventory.
- **A role kept as its own repository is recognised.** Without a `roles`
  folder above it, a file in the role's `tasks`, `handlers`, `defaults`,
  `vars`, `meta` or `library` folder now counts when the role has a
  `meta/main.yml`.

## [2026.6.2]

### Fixed

- **Encrypting a value in a YAML file wrote a vault Ansible couldn't load.**
  The vault text replaced the value as it was, without the `!vault` tag and
  without indentation, so the file was invalid YAML, or YAML read the vault
  as a plain string. A value, or its whole `key: value` line, now becomes
  `key: !vault |` and a block indented under the key, the way
  `ansible-vault encrypt_string` writes it, and keeps its anchor and its
  comment. A `|` or `>` block is encrypted as the text YAML reads for it,
  final line break included; a block that keeps its trailing blank lines
  (`|+`, `>+`), starts with a blank line or has a line of only spaces is
  refused, so its text is never misread. Decrypting a
  `!vault` value puts the secret back
  in place as a quoted string, or as a `|` block when it has several lines,
  so a value
  such as `yes` or `0123` stays a string. In a YAML file, any other
  selection (part of a value, several keys, a value inside `{ }` or `[ ]`)
  is refused with a message that says why, before the password is asked.
  The whole file, and files that aren't YAML, work as before.
- **Decrypting a vault with Windows line breaks failed with an IDE error
  that quoted part of the secret.** The decrypted text now goes into the
  file with LF line breaks, and any other error after decryption is a
  plain message that repeats nothing of the text.
- **Ansible detection leaves more YAML alone, and finds more Ansible.**
  - A Helm `values.yaml` and Istio resources are no longer opened as
    Ansible. A group's `hosts:` now counts as an inventory only when it
    holds a mapping of hosts, and a file with `apiVersion:` and `kind:` at
    its root is never claimed by its content.
  - A `playbooks` folder high up in a path no longer claims every YAML
    file below it. The path counts for files right inside a `playbooks`
    folder, or in its `group_vars`, `host_vars`, `vars`, `tasks`,
    `handlers`, `inventory` and `inventories` folders. Any other file is claimed only
    by its content.
  - A role inside a repository that sits under another `roles` folder is
    recognized by its path.
  - An upper-case `.YML` or `.YAML` file is now read anywhere, not only in
    the folders the path recognizes.
- **A handler with `listen:` is checked like any other task.** Its
  `listen:` was read as a second module, so no safety check ran on it.
- **A missing `no_log` is flagged for `url_password` in `uri` and
  `get_url`, and for `community.general.htpasswd`.** `url_password` is the
  option's own name and `password` only its alias, and the collection name
  of `htpasswd` wasn't on the list.
- **The privacy notice says what the rating prompt counts:** successful
  Ansible Vault encryptions and decryptions, not findings.
- **A task file outside a `tasks` or `handlers` folder is checked.** A
  top-level list counted as tasks only when a folder with one of those
  names sat somewhere in its path, so a task file a playbook includes
  from next to it (`include_tasks: common.yml`) wasn't checked. The
  item's own keys now decide it, the way Ansible does: an item with
  `hosts` or `import_playbook` is a play, any other item is a task.
- **A `login_password` taken from the loop item is flagged without
  `no_log`.** The database modules hide their own `login_password`, but
  Ansible prints every loop item, in full with `-v` even when
  `loop_control.label` is set. `ansible.mysql.mysql_user`, where the
  MySQL modules moved, is checked for its `password` like
  `community.mysql.mysql_user`.
- **Ansible detection reads any indentation.** An inventory indented with
  four spaces wasn't detected by its content, and the text of a `|` or
  `>` block was read as keys, so a block whose text looked like a play or
  an inventory could claim a file.
- **A Docker Compose file with a service, network or volume named `hosts`
  is no longer opened as an inventory.** A group's `hosts:` counted as an
  inventory when the first line under it looked like a host, as
  `image: nginx` does. Every entry under it now has to be something a host
  can hold (nothing, `null`, a mapping, an anchor or an alias), since
  Ansible stops on a host whose value is text or a list. A file named like
  a Compose file (`compose.yaml`, `docker-compose.yml` and their variants)
  is never read as an inventory; a playbook or a role's task file with
  such a name is still read as Ansible.
- **An unquoted `key=value` argument keeps a Jinja expression with spaces
  together** (`login_password={{ item.pw }}`), the way Ansible splits it.
  It was cut at the first space.

## [2026.6.1]

### Fixed

- **Pro features stay Pro while the IDE starts.** Module completion, Jinja2
  highlighting, the safety checks and role navigation are offered only once
  the license is confirmed, not while the IDE's license service is still
  loading.
- **Ansible detection leaves other YAML alone.** Kubernetes Ingress files,
  Docker Compose files with `extra_hosts`, Taskfiles, GitLab CI and
  Concourse pipelines, and files with a commented-out `hosts:` are no
  longer opened as Ansible. Upper-case `.YML`/`.YAML` files and playbooks
  after a long comment header are recognized.
- **Safety checks read Ansible the way Ansible does.** Every boolean
  spelling Ansible accepts counts (`on`, `1`, `y`, `t`, `off`, `0`...), for
  `no_log`, `validate_certs`, `update_only`/`only_upgrade` and `create`.
  Arguments written as `key=value` (`git: repo=... version=HEAD`,
  `user: name=x password=...`) are checked too. A `|` after an escaped
  quote or inside a shell comment is no longer reported as a pipeline.
- **Jinja2 warnings.** No false warnings for nested YAML mappings
  (`{a: {b: 1}}`), a `}}` inside a quoted string, or `{% raw %}` blocks.
- **Migration check.** Per-interface facts (`ansible_eth0`,
  `ansible_ens192`, `ansible_lo`...) are found, and a fact after an
  escaped quote in a double-quoted value is no longer missed.
- **Role navigation.** Ctrl+Click works with
  `ansible.builtin.include_role`/`import_role` and with
  `- role: nginx` entries under `roles:`.
- **Ansible Vault.** An empty password, or a vault block that is cut short
  or edited by hand, shows a clear message instead of an IDE error.
  Decryption refuses an empty password, like encryption already did.
- Module descriptions in the completion popup no longer show
  documentation markup such as `C(apt-repo)`, and the keys of a play
  (`hosts`) no longer get module suggestions.
- The rating prompt counts Vault operations correctly when several
  finish at the same time.

### Changed

- New plugin icon.

## [2026.6.0]

### Changed

- **The ansible-core 2.20 migration check is now part of Ansible
  Companion Pro.** Any installation that runs this version or a later one
  before November 2, 2026 keeps it without a license. Ansible Vault
  encryption and decryption stay free.
- The plugin description lists the free and the Pro features separately.
- `PRIVACY.md` describes the values the plugin keeps in the IDE's local
  settings.

## [2026.5.0]

### Added

- **Migration check for ansible-core 2.20 (free).** Gathered facts used as
  top-level variables (`ansible_os_family`, `ansible_distribution`,
  `ansible_default_ipv4`, ...) get a weak warning and a quick fix that
  rewrites them to `ansible_facts.os_family` (also as **Fix all in file**).
  ansible-core 2.20 deprecates injecting facts as variables and 2.24 stops
  (`INJECT_FACTS_AS_VARS` becomes `False`). Checked inside `{{ }}`/`{% %}`
  and in `when`/`failed_when`/`changed_when`/`until`/`that`; connection
  settings and magic variables (`ansible_host`, `ansible_user`,
  `ansible_python_interpreter`, ...) are never reported, nor is text inside
  a quoted string or a variable reached through another object. It is a
  normal inspection, so it can be turned off or re-leveled.
- The rest of `ansible-lint`'s `safety` profile (Ansible Companion Pro),
  still with no binary required:
  - A package manager task with `state: latest` (`package-latest`): fine with
    `update_only: true` (dnf/yum) or `only_upgrade: true` (apt); a `state`
    given by a Jinja expression is never flagged; the old `key=value` style is
    read for these tasks.
  - `git` with `version: HEAD`, or `hg` with `revision: tip` (`latest`):
    only an explicit reference is reported, not an omitted version.
  - A dict or list as `copy`'s `content` (`avoid-implicit[copy-content]`).

### Fixed

- Review/star CTA now links to this plugin's own Marketplace
  reviews page instead of the vendor's generic plugin list.

## [2026.4.0]

### Added

- Three more security hygiene checks (Ansible Companion Pro), from
  `ansible-lint`'s `safety` profile and still with no binary required:
  - A file or directory created without an explicit `mode`
    (`risky-file-permissions`): skipped where no file is actually
    created, including `file` with its default state.
  - An unquoted decimal `mode: 755`, which YAML reads as 755 decimal
    and sets permissions 01363 (`risky-octal`), only when the
    resulting permissions are actually nonsensical.
  - A `shell` pipeline without `set -o pipefail`
    (`risky-shell-pipe`): `||`, Jinja filters, and `|` inside quotes
    aren't mistaken for pipes.

### Fixed

- The vault-shaped `include_vars` check now also catches the
  free-form style `include_vars: secrets/prod.vault.yml`, which it
  previously missed.
- Arguments passed through a task's `args:` are now read by every
  check (e.g. `args: { validate_certs: false }`).
- The README credited the vault-shaped `include_vars` check to
  `ansible-lint`'s `safety` profile. It has no `ansible-lint`
  equivalent: it's backed by CVE-2024-8775. Each check's actual
  source is now listed individually.

## [2026.3.0]

### Added

- Security hygiene checks (Ansible Companion Pro): three static checks
  with no `ansible-lint`/`ansible-core` binary required: a
  password-shaped argument set without `no_log` (CVE-2021-20191), an
  `include_vars` load of a vault/secret-shaped filename without
  `no_log` (CVE-2024-8775), and a hardcoded `validate_certs: false`.
  `no_log` inherited from an enclosing `block:`/`rescue:`/`always:` is
  correctly recognized as protection. Standard mechanism used
  catalog-wide since 2026-08-24 applies here too (review/star CTA
  stays unaffected: these checks never trigger it, same as every
  other passive inspection).

## [2026.2.1]

### Added

- Review/star CTA: after 5 successful Vault encrypt/decrypt operations
  (never counted for a cancelled dialog or a failed decrypt), a
  one-time notification asks whether to rate the plugin on
  Marketplace, with a permanent "Don't ask again" option.

## [2026.2.0]

### Added

- Ctrl+Click / Ctrl+B navigation (Ansible Companion Pro) from a role
  reference straight to that role's `tasks/main.yml`: works from a
  `roles:` list entry and from `include_role`/`import_role`'s `name:`
  key. The first concrete piece of "role support", listed as pending
  since the very first release.
- FQCN-aware completion (Ansible Companion Pro) now also covers
  `community.general` (566 modules, 11 deprecated modules excluded at
  fetch time) and `ansible.posix` (14 modules), on top of the existing
  69 `ansible.builtin` modules, 649 total, up from 69. Each module's
  description is its real `short_description` from the module's own
  `DOCUMENTATION` docstring in the upstream
  `ansible-collections/community.general` and
  `ansible-collections/ansible.posix` repositories (`main` branch),
  fetched the same way the original `ansible.builtin` set was.

### Changed

- `AnsibleModule` now carries an explicit `namespace` field instead of
  hardcoding `ansible.builtin.` as the FQCN prefix: internal-only
  change, no user-facing behavior difference for existing
  `ansible.builtin.*` completions.

## [2026.1.1]

### Fixed

- Removed internal Marketplace account/support details that had been
  mistakenly documented in this changelog and in `plugin.xml`: no
  user-facing change.

## [2026.1.0]

### Changed

- **Version scheme**: this plugin now versions as `YYYY.MINOR.PATCH`
  (JetBrains's own convention for Paid/Freemium plugins) instead of
  semver (`0.1.x`), required by a hard Marketplace validation rule:
  `<product-descriptor>`'s `release-version` must share its leading
  digits with the plugin's own version (`release-version=20261` only
  validates against a plugin version starting `2026.1`), confirmed by
  a real local `verifyPlugin` failure, not assumed from documentation
  alone.

### Added

- `<product-descriptor>` in `plugin.xml`, required to complete the
  Freemium pricing model JetBrains approved for this plugin:
  `optional="true"` is the attribute that keeps this Freemium rather
  than fully Paid: the plugin still installs and runs with no license
  at all, only the Pro-tier features gate on
  `CheckLicense.isLicensed()`, unchanged.

### Fixed

- FQCN completion no longer fires inside a nested module-parameter key
  (e.g. `copy:\n  <caret>`) -- it's now scoped to a task's own key only
  (`- ansible.builtin.<caret>` or a fresh `- name: x\n  <caret>` line),
  via a new `YamlKeyPositionDetector` that walks every key-value between
  the cursor and the enclosing task, verified against the real YAML PSI
  parser (not just hand-reasoned) with tests covering the exact
  `copy:`/nested-parameter repro from `KNOWN_ISSUES.md`.

## [0.1.5]

### Added

- FQCN-aware completion for `ansible.builtin.*` modules (69 bundled
  modules with real descriptions), scoped to YAML task-key positions:
  the paid Ansible Companion Pro tier. Unlicensed users see a single
  upsell item instead of the real completions.
- Jinja2 (`{{ }}`/`{% %}`/`{# #}`) syntax highlighting inside Ansible

  YAML scalars, also part of the Pro tier: pure text-scan detection, no
  real Jinja2 engine or Python dependency.

### Fixed

- Infinite recursion (`StackOverflowError`) in the Ansible file
  detector: it read file content via `VirtualFile.contentsToByteArray()`,
  which internally re-invokes every registered `FileTypeOverrider`
  (including itself): switched to `getInputStream()`, which doesn't
  touch file-type resolution at all.
- FQCN completion never fired for the single most common case (a
  brand-new task, no `:` typed yet): the YAML-key-position guard only
  checked for an already-parsed `YAMLKeyValue`, which doesn't exist
  until the colon is typed.
- Completion/highlighting guards trusted `PsiFile.fileType == AnsibleYamlFileType`,
  which can silently disagree with `FileTypeOverrider`'s own result for
  the lifetime of an already-open file: both now re-run the same
  detection heuristic directly instead.
- The unlicensed upsell completion item was being added to the result
  set but never rendered: its lookup string didn't satisfy the
  platform's prefix matching against what was already typed. Fixed by
  building the lookup string from the real typed prefix instead of a
  fixed guess.
- `CheckLicense.showRegisterDialog()` (ported from JetBrains's own
  reference license-verification plugin) called an `ActionUtil`
  overload only available from IDE 244 onward, breaking compatibility
  with this plugin's own `sinceBuild=243`: replaced with
  `ActionUtil.invokeAction(AnAction, DataContext, ...)` after two other
  candidates were each confirmed wrong by a real `verifyPlugin` run
  (one didn't exist pre-244, the other is `@ApiStatus.OverrideOnly` and
  can't be invoked by client code).
- `FileTypeOverrider` (the interface `AnsibleFileTypeOverrider`
  implements) is itself `@ApiStatus.Experimental` with no
  non-experimental alternative for this use case: `EXPERIMENTAL_API_USAGES`
  removed from this plugin's `verifyPlugin` failure gate as a
  documented, deliberate exception.

## [0.1.4]

### Changed

- Added a strict local `verifyPlugin` gate (catches
  `@ApiStatus.OverrideOnly`/`Internal`/`Experimental` API usage and
  compatibility problems before Marketplace's own verifier would): no
  user-visible change, confirmed passing clean against all 6 target IDEs.

## [0.1.3]

### Added

- Gap Hunter Labs brand icon (`pluginIcon.svg` / `pluginIcon_dark.svg`).

## [0.1.2]

### Fixed

- The plugin description and both action tooltips (in `plugin.xml`) were
  still hardcoded in Spanish, the same issue fixed in 0.1.1 for the
  dialogs, now in English, consistent with the rest of the listing.

## [0.1.1]

### Fixed

- The encrypt/decrypt dialogs and messages had hardcoded Spanish text,
  inconsistent with the rest of the plugin's UI (English). All
  user-visible text is now in English.

## [0.1.0]

### Added

- Encrypt/decrypt Ansible Vault (1.1/AES256) on the editor selection, via
  the context menu. Own implementation with `javax.crypto` (no
  `ansible-vault` installed, no new dependencies): verified against the
  real test vector from `ansible/ansible`
  (`test/units/parsing/vault/test_vault.py`).
- `sinceBuild=243`, open `untilBuild`: avoids dying from a narrow
  `untilBuild`.

### On hold for 0.2.0

- FQCN-aware completion (`ansible.builtin.*`).
- Correct Jinja2 parsing inside YAML.
- File-type detection that doesn't hijack Kubernetes/Helm/Docker-compose
  YAML.
- Role support, multi-environment variable preview.

[Unreleased]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.7.0...HEAD
[2026.7.0]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.6.2...2026.7.0
[2026.6.2]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.6.1...2026.6.2
[2026.6.1]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.6.0...2026.6.1
[2026.6.0]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.5.0...2026.6.0
[2026.5.0]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.4.0...2026.5.0
[2026.4.0]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.3.0...2026.4.0
[2026.3.0]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.2.1...2026.3.0
[2026.2.1]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.2.0...2026.2.1
[2026.2.0]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.1.1...2026.2.0
[2026.1.1]: https://github.com/GapHunterLabs/ansible-companion/compare/2026.1.0...2026.1.1
[2026.1.0]: https://github.com/GapHunterLabs/ansible-companion/compare/0.1.5...2026.1.0
[0.1.5]: https://github.com/GapHunterLabs/ansible-companion/compare/0.1.4...0.1.5
[0.1.4]: https://github.com/GapHunterLabs/ansible-companion/compare/0.1.3...0.1.4
[0.1.3]: https://github.com/GapHunterLabs/ansible-companion/compare/0.1.2...0.1.3
[0.1.2]: https://github.com/GapHunterLabs/ansible-companion/compare/0.1.1...0.1.2
[0.1.1]: https://github.com/GapHunterLabs/ansible-companion/compare/0.1.0...0.1.1
[0.1.0]: https://github.com/GapHunterLabs/ansible-companion/commits/0.1.0
