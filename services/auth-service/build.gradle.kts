plugins {
    id("org.springframework.boot")
}

dependencies {
    implementation(project(":common"))
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    // PostgreSQL driver
    runtimeOnly("org.postgresql:postgresql")
    // Redis (Lettuce)
    implementation("io.lettuce:lettuce-core")
}

springBoot {
    mainClass = "com.payment.auth.AuthServiceApplication"
}
