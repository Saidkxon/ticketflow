package com.ticketflow.notification;

import com.ticketflow.notification.mail.Mailer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Puts the recording mailer in place of the SMTP one in every integration test. */
@TestConfiguration(proxyBeanMethods = false)
public class TestMailerConfig {

    @Bean
    @Primary
    Mailer recordingMailer() {
        return new RecordingMailer();
    }
}
