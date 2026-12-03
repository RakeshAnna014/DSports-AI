package com.dsports.notification.infrastructure.provider;

import com.dsports.notification.application.port.NotificationProvider;
import com.dsports.notification.domain.model.Notification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * The local and test transport for every channel: it writes one log line and sends nothing. The message body is NOT logged (it can hold an order number, an address or a name);
 * only the channel, the notification id, the type and the subject are. A real transport (an e-mail or SMS vendor) is another {@link NotificationProvider} chosen with
 * {@code notification.provider}; no vendor has been chosen and none is configured.
 */
public class ConsoleNotificationProvider implements NotificationProvider {

    private static final Logger log = LoggerFactory.getLogger(ConsoleNotificationProvider.class);

    @Override
    public Mono<ProviderResult> send(Notification n) {
        log.info("[CONSOLE {}] notification {} ({}) for user {}: {}", n.getChannel(), n.getId(), n.getType(), n.getUserId(), n.getSubject());
        return Mono.just(new ProviderResult(true, "Written to the console, nothing was sent", "console-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    @Override
    public Mono<ProviderResult> retry(Notification n) {
        log.info("[CONSOLE {}] retry {}/{} of notification {}", n.getChannel(), n.getRetryCount(), n.getMaxRetries(), n.getId());
        return send(n);
    }

    @Override
    public Mono<ProviderStatus> getStatus(Notification n) {
        return Mono.just(new ProviderStatus("DELIVERED", "Console provider: nothing is ever sent"));
    }
}
