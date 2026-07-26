package com.boardbuddy.boardbuddyserver;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class BoardBuddyServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(BoardBuddyServerApplication.class, args);
    }

}
