package com.boardbuddies.boardbuddiesserver;

import com.boardbuddies.boardbuddiesserver.api.foundation.AccountController;
import com.boardbuddies.boardbuddiesserver.config.foundation.FoundationSecurityConfig;
import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.repository.foundation.AccountRepository;
import com.boardbuddies.boardbuddiesserver.service.foundation.AccountService;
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
public class BoardBuddiesServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(BoardBuddiesServerApplication.class, args);
    }

}
