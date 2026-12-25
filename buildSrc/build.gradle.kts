plugins { `kotlin-dsl` }

kotlin { jvmToolchain(21) }

repositories {
    gradlePluginPortal()
    mavenCentral()
}

dependencies {
    implementation("org.ow2.asm:asm:9.11.1")
    testImplementation("junit:junit:4.13.2")
}

tasks.test { useJUnit() }
