plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}

// Optional: keep build output outside the source tree.
System.getenv("LUMDOT_BUILD_DIR")?.let { out ->
    allprojects { layout.buildDirectory.set(file("$out/${project.name}")) }
}
