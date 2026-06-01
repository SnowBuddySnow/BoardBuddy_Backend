package com.boardbuddy.boardbuddyserver;

import com.boardbuddy.boardbuddyserver.api.foundation.AccountController;
import com.boardbuddy.boardbuddyserver.config.foundation.FoundationSecurityConfig;
import com.boardbuddy.boardbuddyserver.domain.foundation.Account;
import com.boardbuddy.boardbuddyserver.repository.foundation.AccountRepository;
import com.boardbuddy.boardbuddyserver.service.foundation.AccountService;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackageClasses = {
        AccountController.class,
        FoundationSecurityConfig.class,
        AccountService.class
})
@EntityScan(basePackageClasses = Account.class)
@EnableJpaRepositories(basePackageClasses = AccountRepository.class)
public class BoardBuddyServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(BoardBuddyServerApplication.class, args);
    }

}
