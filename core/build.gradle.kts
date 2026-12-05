plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    // Network sources
    api(libs.commons.net)
    api(libs.smbj)
    api(libs.dcerpc)
    api(libs.jsch)
    api(libs.okhttp)
    // Archives
    api(libs.commons.compress)
    api(libs.xz)
    api(libs.zip4j)
    api(libs.junrar)
    // Phone as FTP server
    api(libs.ftpserver.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.sshd.sftp)
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.test {
    // Non-ASCII file names need a UTF-8 file system encoding on CI.
    environment("LC_ALL", "C.UTF-8")
    environment("LANG", "C.UTF-8")
}
