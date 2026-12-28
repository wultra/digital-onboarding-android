dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenLocal()
        mavenCentral()
        maven {
            url = uri("https://raw.githubusercontent.com/iProov/android/master/maven/")
            content { includeModule("com.iproov.sdk", "iproov") }
        }
    }
}
include(":library")
include(":library-liveness-verification")
include(":library-document-scanning")
include(":library-document-scanning-verify")
