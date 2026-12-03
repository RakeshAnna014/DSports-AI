package com.dsports.notification.infrastructure.provider;

import com.dsports.notification.application.port.NotificationProvider;
import com.dsports.notification.domain.model.NotificationChannel;
import com.dsports.notification.infrastructure.config.NotificationInfrastructureConfiguration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationProviderSelectionTest {

    private final NotificationInfrastructureConfiguration config = new NotificationInfrastructureConfiguration(null, null);
    private final NotificationProvider email = new MockEmailProvider();
    private final NotificationProvider sms = new MockSmsProvider();
    private final NotificationProvider push = new MockPushProvider();

    @Test
    void mock_is_the_default_choice_and_keeps_the_original_stand_ins() {
        var map = config.notificationProviders(email, sms, push, "mock");
        assertThat(map.get(NotificationChannel.EMAIL)).isSameAs(email);
        assertThat(map.get(NotificationChannel.SMS)).isSameAs(sms);
    }

    @Test
    void console_serves_every_channel_and_never_reports_anything_but_a_console_write() {
        var map = config.notificationProviders(email, sms, push, "Console");
        assertThat(map.values()).allMatch(p -> p instanceof ConsoleNotificationProvider);
        assertThat(map.keySet()).containsExactlyInAnyOrder(NotificationChannel.EMAIL, NotificationChannel.SMS, NotificationChannel.PUSH);   // IN_APP has no provider, as before
    }

    @Test
    void an_unknown_provider_stops_start_up_instead_of_silently_dropping_messages() {
        assertThatThrownBy(() -> config.notificationProviders(email, sms, push, "sendgrid")).isInstanceOf(IllegalStateException.class).hasMessageContaining("not available");
    }
}
