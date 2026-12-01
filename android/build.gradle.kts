plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.1.0" apply false
    id("com.google.gms.google-services") version "4.4.2" apply false
}

// OneDrive locks files under the project while it syncs them, which breaks
// Gradle. On a Windows PC the build output goes to local app data instead.
System.getenv("LOCALAPPDATA")?.let { local ->
    // One folder per checkout, so two checkouts never share an output folder.
    val checkout = Integer.toHexString(rootDir.absolutePath.hashCode())
    allprojects { layout.buildDirectory.set(file("$local/logbook-android-build/$checkout/${project.name}")) }
}
