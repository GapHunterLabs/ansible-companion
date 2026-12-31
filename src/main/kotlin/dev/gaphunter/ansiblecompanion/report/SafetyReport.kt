package dev.gaphunter.ansiblecompanion.report

/**
 * One safety finding of the project: the file (relative to the scanned folder, with `/`), the 1-based line and column of
 * the task's module key, the check, and the message the editor shows. [module] and [task] (the task's `name`, empty
 * when it has none) are what a baseline matches on besides the path and the check, so a finding stays accepted when
 * lines above it move.
 */
data class ProjectFinding(
    val path: String,
    val line: Int,
    val column: Int,
    val kind: String,
    val message: String,
    val module: String = "",
    val task: String = "",
)

/**
 * What a baseline left out of a report: findings it accepted, and accepted findings no longer in the project. One in a
 * file that couldn't be checked is neither: it may still be there.
 */
data class BaselineSummary(val accepted: Int, val gone: Int)

/**
 * The outcome of a scan. [filesChecked] counts the Ansible files read; [filesNotReadAsYaml] holds the paths of the
 * `.yml`/`.yaml` files the IDE doesn't read as YAML, so they couldn't be checked: every form of the report names them.
 * [baseline] is null when the project has no baseline file; with one, [findings] holds only what the baseline didn't
 * accept.
 */
data class SafetyReport(
    val toolVersion: String,
    val filesChecked: Int,
    val findings: List<ProjectFinding>,
    val filesNotReadAsYaml: List<String>,
    val baseline: BaselineSummary? = null,
)
