// مرآة Maven Central من Google: تجاوز قيود المعدل (429) التي تخنق runners في GitHub
// وتعطي "Could not download ... Too Many Requests" لأخطاء عشوائية. Gradle يرجع إلى
// mavenCentral إن غابت أثر عن المرآة، فلا تغيير في التواصل أو التوافق.
val centralMirror = "https://maven-central.storage-download.googleapis.com/maven2"

pluginManagement {
    repositories {
        google()
        maven(centralMirror)
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven(centralMirror)
        mavenCentral()
    }
}
rootProject.name = "Lion AI"
include(":app")
