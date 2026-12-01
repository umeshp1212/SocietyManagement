package com.society;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SocietyManagementApplication {

    /** The society operates in IST; keeps LocalDate.now()/LocalDateTime.now() and cron jobs local
     *  even when the container/host JVM defaults to UTC. */
    public static final String APP_TIME_ZONE = "Asia/Kolkata";

    public static void main(String[] args) {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(APP_TIME_ZONE));
        SpringApplication.run(SocietyManagementApplication.class, args);
    }
}
