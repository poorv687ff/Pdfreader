package com.example.data.model

enum class ReadingType {
    BOOK,
    VERTICAL
}

enum class ThemeMode {
    LIGHT,
    DARK
}

data class AppSettings(
    /** -5 (dimmest) .. 0 (Normal) .. +5 (brightest) */
    val dimLightLevel: Int = 0,
    /** 0 (Off) .. 5 (strongest warm amber filter; 4 matches phone eye care) */
    val eyeCareLevel: Int = 0,
    val readingType: ReadingType = ReadingType.BOOK,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val isSoundEnabled: Boolean = true,
    val isReaderLandscape: Boolean = false
)
