package org.surveyhub.core.config

import android.content.Context
import org.surveyhub.core.survey.SurveyRegistry

/**
 * The deployment's configuration as packaged in the app: the repo's `config/`
 * folder is added to both apps' assets (see `patient/build.gradle.kts`), so
 * editing a JSON file there and rebuilding is all it takes.
 */
class AppConfig(val clinic: ClinicConfig, val surveys: SurveyRegistry) {
    companion object {
        @Volatile private var cached: AppConfig? = null

        /** Loads and validates once; a broken config file throws here, at app start. */
        fun get(context: Context): AppConfig = cached ?: synchronized(this) {
            cached ?: load(context.applicationContext).also { cached = it }
        }

        private fun load(ctx: Context): AppConfig {
            val assets = ctx.assets
            fun read(path: String) = assets.open(path).bufferedReader().use { it.readText() }
            val surveyFiles = assets.list("surveys").orEmpty().filter { it.endsWith(".json") }.sorted()
            return AppConfig(
                clinic = ClinicConfig.parse(read("clinic.json")),
                surveys = SurveyRegistry.load(surveyFiles.map { read("surveys/$it") }, read("survey-sets.json")),
            )
        }
    }
}
