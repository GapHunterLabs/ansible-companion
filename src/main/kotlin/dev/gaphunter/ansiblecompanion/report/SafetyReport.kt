package dev.gaphunter.ansiblecompanion.report

/** One safety finding of the project, where the editor shows it: the module key of its task. */
data class ProjectFinding(
    /** Relative to the folder the report covers, with `/` between folders. */
    val path: String,
    /** 1-based. */
    val line: Int,
    /** 1-based, counted in UTF-16 code units, the way SARIF counts columns unless told otherwise. */
    val column: Int,
    val kind: String,
    val message: String,
)

/** What a report says: the findings of [filesChecked] Ansible files, in the order of their path, line and column. */
data class SafetyReport(
    val toolVersion: String,
    val filesChecked: Int,
    val findings: List<ProjectFinding>,
    /** Files named `.yml` or `.yaml` that the IDE doesn't read as YAML (one over its size limit, say), so not checked. */
    val filesNotReadAsYaml: Int,
)
