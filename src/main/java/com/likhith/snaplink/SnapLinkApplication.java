package com.likhith.snaplink;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class SnapLinkApplication {

    public static void main(String[] args) {
        SpringApplication.run(SnapLinkApplication.class, args);
    }
}
