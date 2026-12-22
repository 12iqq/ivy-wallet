import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.2.21"
    kotlin("plugin.serialization") version "2.2.21"
    kotlin("plugin.compose") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
}

// one version for the phone and desktop apps
val appVersion: String = file("../gradle/libs.versions.toml").readLines()
    .first { it.startsWith("version-name") }
    .substringAfter('"')
    .substringBefore('"')

version = appVersion

val appName = "Ivy Wallet UAE"
// the same for every version, so each installer replaces the version before it. Never change it.
val upgradeCode = "2b39981e-90cc-4f06-b612-c33a00a7f058"
val onWindows = System.getProperty("os.name").startsWith("Windows")

// The phone app's report and credit card maths, compiled into the desktop app too, so both show the same numbers
val sharedSources = tasks.register<Sync>("sharedSources") {
    from("../feature/insights/src/main/java") {
        include(
            "com/ivy/insights/Axis.kt",
            "com/ivy/insights/InsightsCalculator.kt",
            "com/ivy/insights/ReportsCalculator.kt",
            "com/ivy/insights/recurring/RecurringCharges.kt",
        )
    }
    from("../shared/data/model/src/main/kotlin") {
        include(
            "com/ivy/data/model/CardDues.kt",
            "com/ivy/data/model/CardStatement.kt",
            "com/ivy/data/model/CreditCardCycle.kt",
            "com/ivy/data/model/CreditCardDetails.kt",
        )
    }
    into(layout.buildDirectory.dir("generated/shared"))
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
    sourceSets.main {
        kotlin.srcDir(sharedSources)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// For "Connect Google Drive": the app's registration with Google, from these secrets in CI
// (docs/Google-Drive-setup.md). Without them the app works as before, without the Google Drive button.
val googleConfig = tasks.register("googleConfig") {
    val keys = listOf("GOOGLE_CLIENT_ID", "GOOGLE_CLIENT_SECRET")
    val values = keys.associateWith { System.getenv(it).orEmpty().trim() }
    val out = layout.buildDirectory.dir("generated/google")
    // a hash, so the secrets aren't kept in Gradle's records of the build
    inputs.property("config", values.toString().hashCode())
    outputs.dir(out)
    doLast {
        // says whether the app has Connect Google Drive, and stops on a secret that can't be right, without showing
        // what's in them
        val missing = keys.filter { values.getValue(it).isEmpty() }
        when {
            missing == keys -> logger.lifecycle("Connect Google Drive: off, as there are no GOOGLE_* secrets")
            missing.isNotEmpty() -> throw GradleException("Connect Google Drive needs ${missing.joinToString()} too")
            !values.getValue("GOOGLE_CLIENT_ID").endsWith(".apps.googleusercontent.com") -> throw GradleException(
                "GOOGLE_CLIENT_ID isn't a Client ID: those end in .apps.googleusercontent.com",
            )
            else -> logger.lifecycle("Connect Google Drive: on")
        }
        val file = out.get().file("google-drive.properties").asFile
        file.parentFile.mkdirs()
        file.writeText(values.entries.joinToString("\n") { (key, value) -> "$key=$value" })
    }
}

// the phone app's fonts
tasks.processResources {
    from(googleConfig)
    from("../shared/ui/core/src/main/res/font") {
        include(
            "raleway_bold.ttf",
            "raleway_extrabold.ttf",
            "raleway_black.ttf",
            "raleway_semibold.ttf",
            "opensans_regular.ttf",
            "opensans_semibold.ttf",
            "opensans_bold.ttf",
        )
        into("font")
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")

    testImplementation(kotlin("test-junit"))
}

compose.desktop {
    application {
        mainClass = "com.ivy.desktop.MainKt"
        // Google Drive through the proxy set in Windows, if there is one
        jvmArgs += "-Djava.net.useSystemProxies=true"

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = appName
            packageVersion = appVersion
            description = "Your Ivy Wallet UAE reports on your computer"
            vendor = "Ivy Wallet UAE Edition"
            // what ./gradlew suggestRuntimeModules lists, on top of the defaults; then Google Drive's: java.net.http
            // to download the backup, jdk.httpserver for the sign-in's answer
            modules("java.instrument", "java.prefs", "jdk.unsupported", "java.net.http", "jdk.httpserver")
            // the uninstaller, from the task below
            appResourcesRootDir.set(layout.buildDirectory.dir("appResources"))

            windows {
                iconFile.set(project.file("icons/ivy-wallet-uae.ico"))
                // in the Start menu, and on the desktop
                menu = true
                menuGroup = appName
                shortcut = true
                // installs for the current user, no admin rights needed
                perUserInstall = true
                upgradeUuid = upgradeCode
            }
        }
    }
}

// "Uninstall Ivy Wallet UAE.exe": a small C# program, built with the C# compiler that comes with Windows. It goes into
// the installer with the app's resources, and finish-installer.ps1 moves it next to the app's own exe.
val uninstaller = tasks.register<Exec>("uninstaller") {
    val source = layout.projectDirectory.file("installer/Uninstaller.cs").asFile
    val icon = layout.projectDirectory.file("icons/ivy-wallet-uae.ico").asFile
    val dir = layout.buildDirectory.dir("uninstaller").get().asFile
    val generated = dir.resolve("Generated.cs")
    val exe = dir.resolve("Uninstall.exe")
    val resource = layout.buildDirectory.file("appResources/windows/Uninstall $appName.exe").get().asFile
    inputs.files(source, icon)
    inputs.property("upgradeCode", upgradeCode)
    inputs.property("version", appVersion)
    outputs.files(exe, resource)
    doFirst {
        dir.mkdirs()
        generated.writeText(
            """
            [assembly: System.Reflection.AssemblyTitle("Uninstall $appName")]
            [assembly: System.Reflection.AssemblyProduct("$appName")]
            [assembly: System.Reflection.AssemblyFileVersion("$appVersion")]

            internal static partial class Uninstaller
            {
                private const string UpgradeCode = "{${upgradeCode.uppercase()}}";
            }
            """.trimIndent(),
        )
    }
    val csc = File(System.getenv("WINDIR") ?: "C:\\Windows", "Microsoft.NET/Framework64/v4.0.30319/csc.exe")
    commandLine(
        csc, "/nologo", "/target:winexe", "/optimize+", "/reference:System.Windows.Forms.dll",
        "/win32icon:$icon", "/out:$exe", source, generated,
    )
    doLast { exe.copyTo(resource, overwrite = true) }
}
tasks.matching { it.name == "prepareAppResources" }.configureEach {
    if (onWindows) dependsOn(uninstaller)
}

// Adds to the installer what jpackage can't: "Uninstall Ivy Wallet UAE" in the Start menu, and a first page for when
// the app is already installed, which offers to update or repair it, or to uninstall it
val finishInstaller = tasks.register<Exec>("finishInstaller") {
    val script = layout.projectDirectory.file("installer/finish-installer.ps1").asFile
    val msiDir = layout.buildDirectory.dir("compose/binaries/main/msi").get().asFile
    commandLine("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script, msiDir)
}
tasks.matching { it.name == "packageMsi" }.configureEach { finalizedBy(finishInstaller) }
