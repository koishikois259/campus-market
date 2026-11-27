package cn.campusmarket.audit.infrastructure;

import cn.campusmarket.audit.application.AuditStore;
import cn.campusmarket.audit.application.Audited;
import java.time.Clock;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

@Configuration(proxyBeanMethods = false)
@EnableTransactionManagement(proxyTargetClass = true, order = Ordered.LOWEST_PRECEDENCE - 1)
public class AuditConfiguration {
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    Advisor successfulOperationAudit(AuditInterceptor audit) {
        // Successful entries are written inside the business transaction.
        return advisor(audit, Ordered.LOWEST_PRECEDENCE);
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    Advisor failedOperationAudit(AuditInterceptor audit) {
        // Failed entries are written after transaction advice releases its database connection.
        return advisor(audit::recordFailure, Ordered.LOWEST_PRECEDENCE - 2);
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    AuditInterceptor auditInterceptor(
            ObjectProvider<AuditStore> store,
            ObjectProvider<PlatformTransactionManager> transactions,
            ObjectProvider<Clock> clock) {
        return new AuditInterceptor(store, transactions, clock);
    }

    private static Advisor advisor(MethodInterceptor interceptor, int order) {
        var advisor =
                new DefaultPointcutAdvisor(
                        AnnotationMatchingPointcut.forMethodAnnotation(Audited.class), interceptor);
        advisor.setOrder(order);
        return advisor;
    }
}
