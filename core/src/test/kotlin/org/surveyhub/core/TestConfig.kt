package org.surveyhub.core

import org.surveyhub.core.config.ClinicConfig
import org.surveyhub.core.survey.SurveyRegistry
import java.io.File

/** Loads the repo's real `config/` folder, so tests check exactly what ships. */
object TestConfig {
    val dir: File = listOf(File("../config"), File("config")).first { File(it, "survey-sets.json").exists() }

    val registry: SurveyRegistry by lazy {
        SurveyRegistry.load(
            File(dir, "surveys").listFiles { f -> f.extension == "json" }!!.sorted().map { it.readText() },
            File(dir, "survey-sets.json").readText(),
        )
    }

    val clinic: ClinicConfig by lazy { ClinicConfig.parse(File(dir, "clinic.json").readText()) }

    fun survey(code: String) = registry.survey(code) ?: error("no survey $code")
}
