package com.ratskey.v2.data.profile

import com.ratskey.engine.AdaptiveWordModel

internal enum class ProfileSection { THEMES, EMOTES, PERSONAL_DICTIONARY, RANKINGS, SETTINGS }

internal data class ProfileTheme(
    val name: String,
    val profileJson: String,
    val baselineJson: String,
)

/** Values are restricted to Boolean, Int and String by the archive codec and settings allowlist. */
internal data class ProfileSettings(val values: Map<String, Any>, val activeTheme: String?)

/** A null section was not selected; an empty, present section is a valid explicit selection. */
internal data class ProfileArchive(
    val themes: List<ProfileTheme>? = null,
    val emotes: List<String>? = null,
    val personalDictionary: Map<String, List<String>>? = null,
    val rankings: List<AdaptiveWordModel.Entry>? = null,
    val settings: ProfileSettings? = null,
) {
    fun sections(): Set<ProfileSection> = buildSet {
        if (themes != null) add(ProfileSection.THEMES)
        if (emotes != null) add(ProfileSection.EMOTES)
        if (personalDictionary != null) add(ProfileSection.PERSONAL_DICTIONARY)
        if (rankings != null) add(ProfileSection.RANKINGS)
        if (settings != null) add(ProfileSection.SETTINGS)
    }

    fun selected(sections: Set<ProfileSection>, themeNames: Set<String>): ProfileArchive =
        ProfileArchive(
            themes = themes?.filter { it.name in themeNames }.takeIf { ProfileSection.THEMES in sections },
            emotes = emotes.takeIf { ProfileSection.EMOTES in sections },
            personalDictionary = personalDictionary.takeIf { ProfileSection.PERSONAL_DICTIONARY in sections },
            rankings = rankings.takeIf { ProfileSection.RANKINGS in sections },
            settings = settings.takeIf { ProfileSection.SETTINGS in sections },
        )
}
