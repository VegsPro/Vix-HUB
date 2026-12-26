package com.vixhub.ms

import android.content.SharedPreferences
import org.json.JSONObject

data class ProjectRepoConfig(
    val repository: String = "",
    val branch: String = "main"
)

object ProjectRepoStore {
    private fun configKey(project: String) =
        "project_repo_" + project.replace(Regex("[^A-Za-z0-9_]"), "_").take(48)

    fun tokenAlias(project: String) =
        "github_repo_" + project.replace(Regex("[^A-Za-z0-9_]"), "_").take(40) + "_token"

    fun load(prefs: SharedPreferences, project: String): ProjectRepoConfig {
        val raw = prefs.getString(configKey(project), null) ?: return ProjectRepoConfig()
        return runCatching {
            val json = JSONObject(raw)
            ProjectRepoConfig(
                repository = json.optString("repository"),
                branch = json.optString("branch", "main")
            )
        }.getOrDefault(ProjectRepoConfig())
    }

    fun save(prefs: SharedPreferences, project: String, config: ProjectRepoConfig) {
        prefs.edit().putString(
            configKey(project),
            JSONObject().put("repository", config.repository.trim())
                .put("branch", config.branch.trim().ifBlank { "main" }).toString()
        ).apply()
    }
}
