package ru.psa.launcher.home.testfixtures

import ru.psa.launcher.home.data.geocoding.ShortAddress

internal fun fakeAddress(
    locality: String = "Shibuya",
    region: String? = "Tokyo",
    line: String = "",
): ShortAddress = ShortAddress(locality, region, line)
