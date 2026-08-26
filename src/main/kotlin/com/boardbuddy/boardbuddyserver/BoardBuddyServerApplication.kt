package com.boardbuddy.boardbuddyserver

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.scheduling.annotation.EnableScheduling

@SpringBootApplication
@EnableScheduling
class BoardBuddyServerApplication

fun main(args: Array<String>) {
    runApplication<BoardBuddyServerApplication>(*args)
}
