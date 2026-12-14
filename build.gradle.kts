plugins {
    id("com.android.library") version "8.11.2"
    `maven-publish`
}

group = "com.github.abdusi"
version = providers.gradleProperty("libraryVersion").getOrElse("v1.0.0")

android {
    namespace = "org.pjsip.pjsua2"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    packaging {
        jniLibs.keepDebugSymbols += "**/*.so"
    }
    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

afterEvaluate {
    publishing {
        publications.create<MavenPublication>("release") {
            groupId = "com.github.abdusi"
            artifactId = "rd-sipengine"
            version = project.version.toString()
            from(components["release"])
            pom {
                name = "TTL SIP library"
                description = "PJSIP Android bindings and native libraries for TTL"
                url = "https://github.com/abdusi/rd-sipengine"
            }
        }
    }
}
