package com.circleup.admin_service;

import static org.assertj.core.api.Assertions.assertThat;

import com.circleup.admin_service.service.AdminOutboxKafkaPublisher;
import com.circleup.admin_service.service.AdminOutboxKafkaPublisherScheduler;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import({PostgresTestcontainersConfig.class, TestJwtSupportConfig.class})
class AdminServiceApplicationTests {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    void contextLoads() {
        Integer one = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
        assertThat(one).isEqualTo(1);
    }

    @Test
    void flywayMigrationAppliesSchemaCleanly() {
        List<String> versions = jdbcTemplate.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = true ORDER BY installed_rank",
                String.class
        );
        assertThat(versions).contains("1", "2");

        List<String> tables = jdbcTemplate.queryForList(
                """
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN ('reports', 'moderation_actions', 'admin_audit_logs', 'outbox_events')
                """,
                String.class
        );
        assertThat(tables).containsExactlyInAnyOrder(
                "reports", "moderation_actions", "admin_audit_logs", "outbox_events");
    }

    @Test
    void outboxKafkaPublisherIsDisabledByDefault() {
        assertThat(applicationContext.getBeansOfType(AdminOutboxKafkaPublisher.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(AdminOutboxKafkaPublisherScheduler.class)).isEmpty();
    }
}
