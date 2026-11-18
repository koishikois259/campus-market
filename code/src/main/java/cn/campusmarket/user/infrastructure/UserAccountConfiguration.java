package cn.campusmarket.user.infrastructure;

import cn.campusmarket.user.domain.AccessPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class UserAccountConfiguration {
    @Bean
    AccessPolicy accessPolicy() {
        return new AccessPolicy();
    }
}
