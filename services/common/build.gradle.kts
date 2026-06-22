plugins {
    id("java-library")
    id("io.spring.dependency-management")
}

dependencyManagement {
    imports {
        mavenBom("org.springframework.boot:spring-boot-dependencies:3.3.3")
    }
}

repositories {
    mavenCentral()
}

dependencies {
    // Spring Web (for DTO annotations)
    api("org.springframework.boot:spring-boot-starter-web")
    // Spring Data JPA (for entity annotations)
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    // Validation
    api("org.springframework.boot:spring-boot-starter-validation")
    // JWT
    api("io.jsonwebtoken:jjwt-api:0.12.6")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:0.12.6")
    runtimeOnly("io.jsonwebtoken:jjwt-jackson:0.12.6")
    // Crypto (Bouncy Castle)
    api("org.bouncycastle:bcprov-jdk18on:1.78.1")
    api("org.bouncycastle:bcpkix-jdk18on:1.78.1")
    // Stripe Java SDK
    api("com.stripe:stripe-java:26.1.0")
    // Jackson JSON
    api("com.fasterxml.jackson.core:jackson-databind")
    api("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
    // PKCS#11 (included in JDK, but we add explicit provider)
    // HikariCP connection pool (included via spring-boot-starter-data-jpa)
}
