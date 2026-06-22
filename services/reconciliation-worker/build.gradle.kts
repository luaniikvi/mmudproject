plugins {
    id("org.springframework.boot")
}

dependencies {
    implementation(project(":common"))
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    // Kafka for consuming events
    implementation("org.springframework.kafka:spring-kafka")
    // PostgreSQL
    runtimeOnly("org.postgresql:postgresql")
}

springBoot {
    mainClass = "com.payment.reconciliation.ReconciliationWorkerApplication"
}
