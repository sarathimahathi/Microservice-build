package com.circleup.media_service;

import com.circleup.media_service.service.AdminEnforcementKafkaListener;
import com.circleup.media_service.service.OutboxKafkaPublisher;
import com.circleup.media_service.service.OutboxKafkaPublisherScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class MediaServiceApplicationTests {

	@Autowired
	private ApplicationContext applicationContext;

	@Test
	void contextLoadsAndOutboxKafkaPublisherIsDisabledByDefault() {
		assertThat(applicationContext.getBeansOfType(OutboxKafkaPublisher.class)).isEmpty();
		assertThat(applicationContext.getBeansOfType(OutboxKafkaPublisherScheduler.class)).isEmpty();
		assertThat(applicationContext.getBeansOfType(AdminEnforcementKafkaListener.class)).isEmpty();
	}

}
