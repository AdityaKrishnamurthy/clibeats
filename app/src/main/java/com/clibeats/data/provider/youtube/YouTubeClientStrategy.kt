@file:Suppress("MaxLineLength")

package com.clibeats.data.provider.youtube

data class YouTubeClientConfig(
    val name: String,
    val clientName: String,
    val clientVersion: String,
    val userAgent: String,
    val osName: String = "Android",
    val osVersion: String = "11",
    val deviceModel: String = "CliBeats",
)

object YouTubeClientStrategy {
    val PRIMARY =
        YouTubeClientConfig(
            name = "IOS",
            clientName = "IOS",
            clientVersion = "20.10.4",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            osName = "iOS",
            osVersion = "18.3.2",
            deviceModel = "iPhone16,2",
        )

    val SECONDARY =
        YouTubeClientConfig(
            name = "ANDROID_VR",
            clientName = "ANDROID_VR",
            clientVersion = "1.60.19",
            userAgent =
                "com.google.android.apps.youtube.vr.oculus/1.60.19 " +
                    "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            osName = "Android",
            osVersion = "12L",
            deviceModel = "Quest 3",
        )

    val TERTIARY =
        YouTubeClientConfig(
            name = "ANDROID_MUSIC",
            clientName = "ANDROID_MUSIC",
            clientVersion = "8.10.52",
            userAgent = "com.google.android.apps.youtube.music/8.10.52 (Linux; U; Android 14; Pixel 8)",
            osName = "Android",
            osVersion = "14",
            deviceModel = "Pixel 8",
        )

    val QUATERNARY =
        YouTubeClientConfig(
            name = "WEB_REMIX",
            clientName = "WEB_REMIX",
            clientVersion = "1.20250601.01.00",
            userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36",
            osName = "Windows",
            osVersion = "10.0",
        )

    val FALLBACK_CHAIN = listOf(PRIMARY, SECONDARY, TERTIARY, QUATERNARY)
}
