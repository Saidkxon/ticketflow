package com.ticketflow.notification.mail;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param from the sender of every mail, for example {@code TicketFlow <no-reply@ticketflow.local>} */
@ConfigurationProperties("ticketflow.notification.mail")
public record MailProperties(@DefaultValue("TicketFlow <no-reply@ticketflow.local>") String from) {
}
