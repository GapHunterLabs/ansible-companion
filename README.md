# Ansible Companion

IntelliJ/PyCharm plugin. **Nine safety checks for Ansible YAML, free, with
no `ansible-lint` or `ansible-core` binary required.** Pro adds quick fixes
for six of the nine, a project safety report, a baseline and the ansible-core 2.20
migration check. It also encrypts and decrypts Ansible Vault (1.1/AES256,
and 1.2 with a vault ID) directly in the editor, without depending on
`ansible-vault` being installed.

![Ansible Companion: free safety checks for Ansible YAML, Pro quick fixes, and the ansible-core 2.20 migration](docs/media/hero.gif)

Each feature on its own:
[Safety checks](docs/media/02-safety-checks.gif) ·
[Quick fixes (Pro)](docs/media/04-quick-fixes.gif) ·
[Safety report and baseline (Pro)](docs/media/05-report-baseline.gif) ·
[ansible-core 2.20 migration (Pro)](docs/media/01-facts-migration.gif) ·
[Ansible Vault in the editor](docs/media/03-vault.gif)

## Why it exists

I built it around problems Ansible users report again and again in
IntelliJ-based IDEs: plugins that claim YAML files they shouldn't touch,
badly parsed Jinja2, and Vault work that needs a terminal. Everything here
runs inside the IDE, with no language server and no Ansible install.

## Why reimplemented, not the `ansible-vault` CLI

Ansible **does not run on native Windows** (`ansible-core` fails to import
`fcntl`/`os.get_blocking`, both POSIX-only), and a good share of this
plugin's real users are on Windows precisely because that's why they need
IntelliJ/PyCharm to edit Ansible in the first place, not a Linux VM with
vim. Asking them to install `ansible-vault` as a prerequisite isn't a way
out.

`AnsibleVaultCipher` reimplements the 1.1/AES256 format, and 1.2, the same
format with a vault ID in its header, with the JDK's own `javax.crypto`,
with zero new dependencies. Verified against real vaults from
`ansible/ansible`'s own tests (`test/units/parsing/vault/test_vault.py` for
1.1, `test/integration/targets/ansible-vault/format_1_2_AES256.yml` for 1.2)
and against a real platform test
(`BasePlatformTestCase`) that confirms the encrypt→decrypt round-trip on a
real editor.

## Usage

![Encrypt an Ansible Vault file directly in the editor](docs/media/03-vault.gif)

Select text in the editor → right-click:
- **Encrypt Selection as Ansible Vault**: asks for the password twice and
  an optional vault ID, and replaces the selection with a
  `$ANSIBLE_VAULT;1.1;AES256` block, or `$ANSIBLE_VAULT;1.2;AES256;<vault id>`
  when a vault ID is given.
- **Decrypt Ansible Vault Selection**: on an already-encrypted block, asks
  for the password and replaces it with the plain text.

Encrypt shows in YAML and plain text files, and in a file of another
language (JSON, XML, properties) when you select the whole file. Decrypt
shows in any text file when the selection touches a vault. A file that
already is a vault isn't encrypted again, and a vault whose content isn't
UTF-8 text, such as a binary key store, isn't decrypted into the editor: a
message says so and the file stays as it was. The password is read the way
`ansible-vault` reads it: spaces, tabs and line breaks at either end are
dropped. It is never saved or cached between uses.

### Safety checks (free)

Nine checks, static, with no `ansible-lint`/`ansible-core` binary required
(they work natively on Windows). They warn in the editor without a
license. Pro has quick fixes for six of the nine.

Package, checkout and content safety:
- A package manager task (`apt`, `dnf`, `yum`, `package`, `pip`, `npm`,
  ...) with `state: latest`: it upgrades on every run, so the play's
  result depends on when it runs. Allowed with `update_only: true`
  (dnf/yum) or `only_upgrade: true` (apt).
- A `git` task with `version: HEAD` (or `hg` with `revision: tip`):
  two runs can deploy different code; pin a tag or a commit.
- `copy` with a dict or list as `content`: written out through an
  undocumented implicit conversion; convert it explicitly
  (`content: "{{ value | to_json }}"`).

Secret exposure:
- A task sets a password-shaped argument (`user.password`,
  `mysql_user.password`, `uri.password`, etc.) without `no_log`:
  the value can end up in console/CI logs (CVE-2021-20191).
- A `login_password` taken from the loop item
  (`login_password: "{{ item.password }}"` on a task with `loop:` or
  `with_*`) without `no_log`: the database modules hide their own
  `login_password`, but Ansible prints every loop item, in full with
  `-v`.
- `include_vars` loads a file whose name looks vault/secret-shaped
  (contains `vault` or `secret`) without `no_log`, including the
  free-form style `include_vars: secrets/prod.vault.yml`
  (CVE-2024-8775).
- `validate_certs` turned off on a task (`false`, `no`, `off`, `0`...).

File and shell hygiene:
- A module that creates a file or directory (`copy`, `template`,
  `file` with `state: directory`/`touch`, `get_url`, `assemble`,
  `archive`, and `lineinfile`/`blockinfile`/`ini_file`/`htpasswd`
  when they'll create the file) without an explicit `mode`: the
  result depends on the remote host's umask. Not flagged for
  `state: absent`/`link`/`hard`, `recurse`, or `file` with its
  default state (which only modifies an existing path).
- An unquoted `mode: 755`: YAML reads it as the decimal number 755,
  which sets permissions 01363, not 0755. Only reported when the
  resulting permissions are actually nonsensical (`mode: 420` is
  exactly 0644 and isn't flagged); quoted and leading-zero values
  never are.
- A `shell` pipeline without `set -o pipefail`: if any command
  before the last one fails, the task can still report success. `||`,
  Jinja filters (`{{ x | default('y') }}`), a `|` inside quotes
  (`grep -E 'a|b'`) and one in a shell comment aren't treated as
  pipes; `command` tasks and tasks with `ignore_errors` aren't
  checked.

The checks read the tasks of a role, the tasks of a play, and a task file
elsewhere when a task near its top uses a full module name
(ansible.builtin.apt) or has two task keywords, such as name and when.
Outside a role or a playbooks folder, a file whose tasks only have name
and a short module name (apt) isn't recognized as Ansible, so it isn't
checked.
`no_log` set on an enclosing `block:`/`rescue:`/`always:` protects
the tasks inside it, same as real Ansible. Arguments given through a
task's `args:` or in the old `key=value` style (`git: repo=x
version=HEAD`) are read too, and booleans are read with every
spelling Ansible accepts (`yes`, `on`, `1`, `true`...). Known
limitations, by design: the vault/secret check is a filename
heuristic (a differently-named vault file won't be flagged),
inheritance is only resolved within the same file (a play-level or
role-level `no_log` won't be picked up), the file permissions
check skips tasks written in the `key=value` style, and a
`login_password` that does more than read the loop item
(`item.a if x else item.b`) isn't followed.

Where each check comes from (this isn't a reimplementation of
`ansible-lint`):
- `no_log` + password → `ansible-lint`'s `no-log-password` (opt-in,
  tagged `security`).
- File permissions, unquoted octal mode, shell pipefail →
  `ansible-lint`'s `risky-file-permissions`, `risky-octal`, and
  `risky-shell-pipe`, from its `safety` profile. Each is a bit
  narrower than upstream, always in the direction of fewer false
  alarms.
- `state: latest` on a package manager task, `version: HEAD` on a
  `git` task (or `revision: tip` on `hg`), and a dict or list as
  `copy`'s `content` → `ansible-lint`'s `package-latest`, `latest`
  and `avoid-implicit[copy-content]`, which complete its `safety`
  profile. `state: latest` is fine with `update_only: true` (dnf/yum)
  or `only_upgrade: true` (apt); only an explicit `HEAD`/`tip` is
  reported, not an omitted version.
- Vault-shaped `include_vars` → backed by CVE-2024-8775; there's no
  `ansible-lint` equivalent.
- `validate_certs` → this plugin's own addition.

### Migrating to ansible-core 2.20 (Pro)

Part of Ansible Companion Pro since version 2026.6.0. It was free before:
any installation that ran version 2026.6.0 or later before November 2,
2026 keeps it without a license (the plugin records the first day it ran
in the IDE's local settings to know that).

ansible-core 2.20 deprecates injecting gathered facts as top-level
variables: `ansible_os_family`, `ansible_distribution`,
`ansible_default_ipv4` and the rest still work in 2.20, but
`INJECT_FACTS_AS_VARS` becomes `False` in 2.24 and only
`ansible_facts['os_family']` keeps working. Every such use in an Ansible
playbook, role or variables file gets a weak warning with a quick fix
(`ansible_os_family` -> `ansible_facts.os_family`, valid in every
supported version; **Fix all in file** rewrites the whole file).

Checked inside `{{ }}`/`{% %}` and in the value of `when`, `failed_when`,
`changed_when`, `until` and `that`. Only names that are gathered facts are
reported. Connection settings and magic variables (`ansible_host`,
`ansible_user`, `ansible_python_interpreter`, `ansible_check_mode`,
`ansible_play_hosts`, ...) keep working and are never touched. Text inside
a quoted string in an expression and variables reached through another
object (`hostvars[h].ansible_os_family`) are left alone. It's an ordinary
inspection (Settings -> Editor -> Inspections -> Ansible), so it can be
turned off or given another severity.

## Ansible Companion Pro

- **Quick fixes for the safety checks**: from a warning's quick-fix menu
  (Alt+Enter), add `no_log: true` to a task that passes a password or
  loads a vault file, set `validate_certs: true`, quote a decimal mode as
  the octal it looks like (`mode: 755` becomes `mode: "0755"`), or replace
  `state: latest` with `state: present`. A file created without a mode
  offers two to pick from, `"0644"` (everyone can read) or `"0600"` (owner
  only), and `"0755"` or `"0700"` for a directory.
  **Fix all safety findings in this file** applies every fix at once except
  the mode, which stays your choice. Where a fix would have to guess, such
  as a templated `no_log`, a mode with an 8 or a 9, or a quoted `key=value`
  line, none is offered and the warning stays. The same goes for a task that
  updates every package (`name: "*"`), where `state: present` would ask for
  something else. A fix on a value with an anchor keeps the anchor, so it
  also changes the tasks that use it through an alias.
- **Project safety report**: **Tools | Ansible Safety Report** exports every
  safety finding of the project to one file, as Markdown to read or attach
  to a review, or as a SARIF 2.1.0 log for code scanning tools. Each
  finding comes with its file, its line and the message the editor shows.
  The report covers the Ansible files under the project folder and leaves
  out excluded folders. The YAML files that couldn't be checked, such as one
  over the IDE's size limit, are named in both formats.
- **Safety baseline**: in the same menu,
  **Save Findings as Baseline** writes the findings the project has today
  to `.gaphunter-ansible-baseline.json` in the project folder, to commit
  with the playbooks. The report then lists only new findings. A finding
  is matched by its file, its check, its module and its task name, so it
  stays accepted when lines above it move. A task without a name can't be
  accepted: its findings stay in the report, and saving says how many were
  left out. The file holds no line and no value from a task, and the editor
  still shows every finding.
- FQCN-aware completion: `ansible.builtin.*` (71 modules, as of
  ansible-core 2.22.1), `community.general.*` (566 modules), and
  `ansible.posix.*` (14 modules), 651 total. A builtin module that
  ansible-core deprecates but still ships, such as `apt_key`, is offered
  struck through, with the release that removes it and its replacement.
- Jinja2 (`{{ }}`/`{% %}`/`{# #}`) syntax highlighting inside Ansible
  YAML, also for an expression that runs over several lines of one value.
- Ctrl+Click / Ctrl+B navigation from a role reference (a `roles:` entry,
  as a plain name or as `- role: name`, or the `name:` of `include_role`/
  `import_role`, short or fully qualified) to that role's
  `tasks/main.yml`.

All of it is Pro, together with the ansible-core 2.20 migration check
above. The safety checks, Vault encrypt/decrypt and the file-type
detection that leaves Kubernetes, Helm and Docker Compose YAML alone stay
free. Detection reads a file's path, its name and its first lines; a
Compose file under another name than `compose.yaml` or
`docker-compose.yml` (or their variants), with a service named `hosts`
whose keys all hold mappings, still reads as an inventory, since the same
text is one.

Multi-environment variable preview isn't built yet.

### Buying for a team

Pro licenses, for one developer or a whole team, are sold only through
JetBrains Marketplace: open the [Pricing tab](https://plugins.jetbrains.com/plugin/33082-ansible-companion/pricing) on the plugin's
page. JetBrains Marketplace handles checkout and license management.

## Support

- **Bugs and feature requests:** [GitHub Issues](https://github.com/GapHunterLabs/ansible-companion/issues)
- **Questions, or custom rules for a team's codebase:** **contact@gaphunterlabs.com**
- **Security vulnerabilities:** report privately as described in [SECURITY.md](SECURITY.md), not in a public issue.
- **Privacy and network behavior:** [PRIVACY.md](PRIVACY.md)

## Support this project

If this tool saved you time, a star on GitHub helps other developers find it: https://github.com/GapHunterLabs/ansible-companion

## Development

```
./gradlew test           # unit + platform tests
./gradlew buildPlugin     # generates build/distributions/*.zip
./gradlew verifyPlugin    # checks compatibility against real IDEs
```

`runIde` (spins up a full IntelliJ instance) is reserved for occasional
verification, not the everyday loop. To test editor actions, a platform
test (`BasePlatformTestCase`, see
`src/test/kotlin/.../vault/VaultEditorOpsTest.kt`) is faster and doesn't
depend on mouse clicks.

## License

The source code is licensed under the Apache License 2.0. See `LICENSE`.

The plugin published on JetBrains Marketplace is distributed under the [Gap Hunter Labs End User License Agreement](https://gaphunterlabs.github.io/eula/) ([Spanish](https://gaphunterlabs.github.io/es/eula/)). The EULA covers the paid license for the Pro features (bought on JetBrains Marketplace), warranty, liability, and support. It does not restrict any right the Apache License gives you over the source code.
