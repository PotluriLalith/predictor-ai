package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.db.DatasetScopes
import com.example.data.db.ExamTypes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.jeeDataStore: DataStore<Preferences> by preferencesDataStore(name = "jee_settings")

data class UserPrefsState(
    val activeExamType: String = ExamTypes.JEE_MAIN,
    val targetYear: Int = 2026,
    val targetSession: String = "Session 1",
    val datasetScope: String = DatasetScopes.VERIFIED_UPLOADED_ONLY,
    val includeReferenceData: Boolean = false,
    val themeMode: String = "SYSTEM",
    val disabledModels: Set<String> = emptySet(),
    val fromYearFilter: Int = 2015,
    val toYearFilter: Int = 2025,
    val toYearFilterExplicit: Boolean = false,
    val strictLatestSyllabus: Boolean = true,
    val useNtaPriors: Boolean = true,
    val llmBackendMode: String = "AUTO_GPU_FALLBACK",
) {
    /** Effective upper bound of the history window: tracks targetYear automatically unless overridden. */
    val effectiveToYear: Int
        get() = if (toYearFilterExplicit) toYearFilter else targetYear
}

class UserPreferences(private val context: Context) {
    private object Keys {
        val ACTIVE_EXAM = stringPreferencesKey("active_exam_type")
        val TARGET_YEAR = intPreferencesKey("target_year")
        val TARGET_SESSION = stringPreferencesKey("target_session")
        val DATASET_SCOPE = stringPreferencesKey("dataset_scope")
        val INCLUDE_REF = booleanPreferencesKey("include_reference_data")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DISABLED_MODELS = stringSetPreferencesKey("disabled_models")
        val FROM_YEAR = intPreferencesKey("from_year_filter")
        val TO_YEAR = intPreferencesKey("to_year_filter")
        val TO_YEAR_EXPLICIT = booleanPreferencesKey("to_year_filter_explicit")
        val STRICT_LATEST_SYLLABUS = booleanPreferencesKey("strict_latest_syllabus")
        val USE_NTA_PRIORS = booleanPreferencesKey("use_nta_priors")
        val LLM_BACKEND_MODE = stringPreferencesKey("llm_backend_mode")
    }

    val state: Flow<UserPrefsState> = context.jeeDataStore.data.map { prefs ->
        val scope = prefs[Keys.DATASET_SCOPE] ?: DatasetScopes.VERIFIED_UPLOADED_ONLY
        val targetYr = prefs[Keys.TARGET_YEAR] ?: 2026
        val explicitTo = prefs[Keys.TO_YEAR_EXPLICIT] ?: false
        UserPrefsState(
            activeExamType = prefs[Keys.ACTIVE_EXAM] ?: ExamTypes.JEE_MAIN,
            targetYear = targetYr,
            targetSession = prefs[Keys.TARGET_SESSION] ?: "Session 1",
            datasetScope = scope,
            includeReferenceData = prefs[Keys.INCLUDE_REF] ?: (scope == DatasetScopes.EXAM_WITH_REFERENCE),
            themeMode = prefs[Keys.THEME_MODE] ?: "SYSTEM",
            disabledModels = prefs[Keys.DISABLED_MODELS] ?: emptySet(),
            fromYearFilter = prefs[Keys.FROM_YEAR] ?: 2015,
            toYearFilter = prefs[Keys.TO_YEAR] ?: (targetYr - 1),
            toYearFilterExplicit = explicitTo,
            strictLatestSyllabus = prefs[Keys.STRICT_LATEST_SYLLABUS] ?: true,
            useNtaPriors = prefs[Keys.USE_NTA_PRIORS] ?: true,
            llmBackendMode = prefs[Keys.LLM_BACKEND_MODE] ?: "AUTO_GPU_FALLBACK",
        )
    }

    suspend fun setActiveExamType(examType: String) {
        context.jeeDataStore.edit { it[Keys.ACTIVE_EXAM] = examType }
    }

    suspend fun setTargetYear(year: Int) {
        context.jeeDataStore.edit {
            it[Keys.TARGET_YEAR] = year
            if (it[Keys.TO_YEAR_EXPLICIT] != true) {
                it[Keys.TO_YEAR] = year
            }
        }
    }

    suspend fun setTargetSession(session: String) {
        context.jeeDataStore.edit { it[Keys.TARGET_SESSION] = session }
    }

    suspend fun setDatasetScope(scope: String) {
        context.jeeDataStore.edit {
            it[Keys.DATASET_SCOPE] = scope
            it[Keys.INCLUDE_REF] = (scope == DatasetScopes.EXAM_WITH_REFERENCE)
        }
    }

    suspend fun setIncludeReferenceData(include: Boolean) {
        context.jeeDataStore.edit {
            it[Keys.INCLUDE_REF] = include
            it[Keys.DATASET_SCOPE] = if (include) DatasetScopes.EXAM_WITH_REFERENCE else DatasetScopes.VERIFIED_UPLOADED_ONLY
        }
    }

    suspend fun setYearRange(fromYear: Int, toYear: Int) {
        context.jeeDataStore.edit {
            it[Keys.FROM_YEAR] = fromYear
            it[Keys.TO_YEAR] = toYear
            it[Keys.TO_YEAR_EXPLICIT] = true
        }
    }

    suspend fun resetToYearFilterAuto() {
        context.jeeDataStore.edit {
            it[Keys.TO_YEAR_EXPLICIT] = false
            it[Keys.TO_YEAR] = it[Keys.TARGET_YEAR] ?: 2026
        }
    }

    suspend fun setThemeMode(mode: String) {
        context.jeeDataStore.edit { it[Keys.THEME_MODE] = mode }
    }

    suspend fun toggleModelEnabled(modelName: String) {
        context.jeeDataStore.edit { prefs ->
            val current = prefs[Keys.DISABLED_MODELS]?.toMutableSet() ?: mutableSetOf()
            if (current.contains(modelName)) current.remove(modelName) else current.add(modelName)
            prefs[Keys.DISABLED_MODELS] = current
        }
    }

    suspend fun setStrictLatestSyllabus(enabled: Boolean) {
        context.jeeDataStore.edit { it[Keys.STRICT_LATEST_SYLLABUS] = enabled }
    }

    suspend fun setUseNtaPriors(enabled: Boolean) {
        context.jeeDataStore.edit { it[Keys.USE_NTA_PRIORS] = enabled }
    }

    suspend fun setLlmBackendMode(mode: String) {
        context.jeeDataStore.edit { it[Keys.LLM_BACKEND_MODE] = mode }
    }
}
