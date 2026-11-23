pluginManagement {
    repositories {
        google()
        // مرآة Maven Central من Google: تجاوز قيود المعدل (429) التي تخنق runners في GitHub.
        // Gradle يرجع إلى mavenCentral إن غاب أثر عن المرآة، فلا تغيير في التوافق.
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // نفس المرآة: تنزيلات المكتبات تمر من هنا أولاً بدل Maven Central المخنوق أحياناً بـ 429.
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        mavenCentral()
    }
}
rootProject.name = "Lion AI"
include(":app")
