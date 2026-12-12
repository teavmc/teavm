/*
 *  Copyright 2026 teavmc contributors.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

plugins {
    `java-library`
}

description = "Java agent running code written against the interop API on a plain JVM"

javaVersion {
    version = JavaVersion.VERSION_25
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

dependencies {
    compileOnly(project(":interop:core"))
}

// every Jar task: the published artifact is relocateJar (dependency-relocation plugin), not jar
tasks.withType<Jar>().configureEach {
    manifest {
        attributes("Premain-Class" to "org.teavm.interop.jvm.Agent")
    }
}
