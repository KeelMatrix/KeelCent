import com.android.build.api.variant.HostTestBuilder
import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import com.google.gms.googleservices.GoogleServicesTask
import com.google.gson.JsonParser

plugins {
    id("com.android.application")
    id("com.google.gms.google-services") apply false
    id("com.google.devtools.ksp")
    id("androidx.room")
    id("org.jetbrains.kotlin.plugin.compose")
}

val firebaseFiles = listOf("debug", "debug2", "release").associateWith { file("src/$it/google-services.json") }
val productionProjectId = providers.gradleProperty("keelcentProductionProjectId")
    .orElse(providers.environmentVariable("KEELCENT_PRODUCTION_PROJECT_ID"))

// Do not include values or parsing exceptions in build logs. A client file can contain several apps.
object FirebaseClient {
    fun verify(settings: File, appId: String, production: String?, development: List<File>) {
        check(settings.isFile) { "Missing src/${settings.parentFile.name}/google-services.json." }
        val valid = runCatching {
            val root = JsonParser.parseString(settings.readText()).asJsonObject
            val info = root["project_info"].asJsonObject
            val id = info["project_id"].asString
            val number = info["project_number"].asString
            require(id.isNotBlank() && number.matches(Regex("[0-9]+")))
            if (production != null) {
                require(id == production && !Regex("(^|-)(dev|development|debug)(-|$)").containsMatchIn(id))
                for (file in development.filter { it.isFile }) {
                    val dev = JsonParser.parseString(file.readText()).asJsonObject["project_info"].asJsonObject
                    require(dev["project_id"].asString != id && dev["project_number"].asString != number)
                }
            }
            val client = root["client"].asJsonArray.single {
                it.asJsonObject["client_info"].asJsonObject["android_client_info"]
                    .asJsonObject["package_name"].asString == appId
            }.asJsonObject
            require(client["client_info"].asJsonObject["mobilesdk_app_id"].asString.startsWith("1:$number:android:"))
            require(client["api_key"].asJsonArray.first().asJsonObject["current_key"].asString.isNotBlank())
            val web = client["oauth_client"].asJsonArray.first { it.asJsonObject["client_type"].asInt == 3 }
            val oauthId = web.asJsonObject["client_id"].asString
            require(oauthId.startsWith("$number-") && oauthId.endsWith(".apps.googleusercontent.com"))
        }.isSuccess
        check(valid) { "Check the Firebase project, Android client and Google OAuth configuration for $appId." }
    }
}

android {
    namespace = "io.github.keelmatrix.keelcent"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    testBuildType = providers.gradleProperty("deviceVariant").getOrElse("debug")

    defaultConfig {
        applicationId = "io.github.keelmatrix.keelcent"
        minSdk = 29
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 13
        versionName = "1.1.0"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        create("debug2") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".debug2"
            matchingFallbacks += "debug"
        }
        release {
            isDebuggable = false
            signingConfig = null // Sign the verified unsigned APK outside Gradle.
        }
        forEach {
            val configured = it.name == "release" || firebaseFiles.getValue(it.name).isFile
            it.buildConfigField("boolean", "CLOUD_CONFIGURED", configured.toString())
            if (!configured) it.resValue("string", "default_web_client_id", "")
        }
    }

    sourceSets.getByName("test").resources.directories.add("schemas")
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.maxHeapSize = "768m"
            it.maxParallelForks = 1
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
    bundle { language { enableSplit = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    beforeVariants { variant ->
        variant.hostTests.getValue(HostTestBuilder.UNIT_TEST_TYPE).enable = true
    }
    onVariants { variant ->
        val name = variant.name
        val release = name == "release"
        val settings = firebaseFiles.getValue(name)
        if (!release && !settings.isFile) return@onVariants

        // The plugin's default search also considers common files. Register its processor
        // only for this variant so removing a client never reuses stale generated resources.
        val suffix = name.replaceFirstChar { it.uppercaseChar() }
        val appId = variant.applicationId
        val development = firebaseFiles.filterKeys { it != "release" }.values.toList()
        val validate = tasks.register("validate${suffix}Firebase") {
            doLast {
                val expected = if (release) checkNotNull(productionProjectId.orNull?.takeIf { it.isNotBlank() }) {
                    "Set KEELCENT_PRODUCTION_PROJECT_ID or -PkeelcentProductionProjectId for release builds."
                } else null
                FirebaseClient.verify(settings, appId.get(), expected, development)
            }
        }
        val output = layout.buildDirectory.file("generated/firebase/$name/gmpAppId.txt")
        val processor = tasks.register<GoogleServicesTask>("process${suffix}GoogleServices") {
            dependsOn(validate)
            applicationId.set(appId)
            googleServicesJsonFiles.set(listOf(settings))
            missingGoogleServicesStrategy.set(MissingGoogleServicesStrategy.ERROR)
            debugBuild.set(!release)
            appCheckConfigFiles.set(emptyList())
            gmpAppId.set(output)
        }
        variant.sources.res!!.addGeneratedSourceDirectory(processor, GoogleServicesTask::outputDirectory)
    }
}

room { schemaDirectory("$projectDir/schemas") }

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:35.3.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.zxing:core:3.6.0")
    implementation("com.google.firebase:firebase-firestore")
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.2.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
    implementation("androidx.work:work-runtime:2.12.0")
    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    testImplementation("org.robolectric:robolectric:4.18.1")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
