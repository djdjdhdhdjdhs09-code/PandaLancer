package com.panda.lancer.data

import java.io.File

data class VersionEntry(
    val id: String,
    val type: String,
    val url: String,
    val sha1: String,
    val releaseTime: String,
)

enum class Loader(val label: String) { VANILLA("Vanilla"), FABRIC("Fabric") }

data class DownloadItem(
    val url: String,
    val file: File,
    val sha1: String?,
    val size: Long,
    val label: String,
    val strict: Boolean = false,
    val classpath: Boolean = false,
)

data class FabricProfile(
    val loaderVersion: String,
    val mainClass: String,
    val libraries: List<DownloadItem>,
    val jvmArgs: List<String>,
    val gameArgs: List<String>,
)
