package com.circleup.expense_service;

import com.circleup.expense_service.client.FailClosedGroupMembershipClient;
import com.circleup.expense_service.client.GroupMembershipClient;
import com.circleup.expense_service.config.KafkaPublishingConfig;
import com.circleup.expense_service.service.OutboxPublisherService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class ExpenseServiceApplicationTests {

	@Autowired
	private ApplicationContext applicationContext;

	@Test
	void contextLoadsAndDefaultsFailClosed() {
		assertTrue(applicationContext.getBeansOfType(OutboxPublisherService.class).isEmpty());
		assertTrue(applicationContext.getBeansOfType(KafkaPublishingConfig.class).isEmpty());
		assertInstanceOf(
				FailClosedGroupMembershipClient.class,
				applicationContext.getBean(GroupMembershipClient.class)
		);
	}

}
