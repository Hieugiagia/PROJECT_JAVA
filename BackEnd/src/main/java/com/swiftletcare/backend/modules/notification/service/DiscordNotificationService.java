package com.swiftletcare.backend.modules.notification.service;

import com.swiftletcare.backend.modules.auth.repository.UserRepository;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.utils.FileUpload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.List;
import java.util.function.Function;

@Service
public class DiscordNotificationService implements AlertNotifier {
    private static final Logger log = LoggerFactory.getLogger(DiscordNotificationService.class);

    private final DiscordBotService botService;
    private final UserRepository userRepository;

    public DiscordNotificationService(DiscordBotService botService, UserRepository userRepository) {
        this.botService = botService;
        this.userRepository = userRepository;
    }

    @Override
    public boolean sendAlertWithImage(String text, String imageUrl) {
        if (text == null || text.isBlank()) {
            log.warn("Discord alert text was empty; message was not sent");
            return false;
        }
        // The text carries the alert itself: a missing or non-public image URL
        // only costs us the picture, never the warning.
        if (isPublicHttpsUrl(imageUrl)) {
            return sendToLinkedUsers(user -> user.openPrivateChannel().complete()
                    .sendMessage(text)
                    .setEmbeds(new EmbedBuilder().setImage(imageUrl).build())
                    .complete());
        }
        // Discord cannot fetch a localhost/LAN URL, but the backend can: pull the
        // bytes and upload them as an attachment so snapshot alerts still carry
        // their picture without a public tunnel.
        boolean textSent = sendText(text);
        boolean imageSent = sendImageBytes(fetchImage(imageUrl));
        if (!imageSent && imageUrl != null && !imageUrl.isBlank()) {
            log.warn("Discord alert image could not be delivered; alert sent without the image");
        }
        return textSent || imageSent;
    }

    /**
     * Downloads an image the backend can reach (for example a presigned S3 URL on
     * localhost). Returns an empty array when the download fails.
     */
    private byte[] fetchImage(String imageUrl) {
        try {
            HttpURLConnection connection =
                    (HttpURLConnection) URI.create(imageUrl).toURL().openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setRequestMethod("GET");
            if (connection.getResponseCode() != 200) {
                log.warn("Discord alert image download failed with HTTP {}", connection.getResponseCode());
                connection.disconnect();
                return new byte[0];
            }
            try (InputStream stream = connection.getInputStream()) {
                return stream.readAllBytes();
            } finally {
                connection.disconnect();
            }
        } catch (IOException | IllegalArgumentException exception) {
            log.warn("Discord alert image could not be downloaded ({})",
                    exception.getClass().getSimpleName());
            return new byte[0];
        }
    }

    private boolean sendImageBytes(byte[] image) {
        if (image.length == 0) return false;
        return sendToLinkedUsers(user -> user.openPrivateChannel().complete()
                .sendFiles(FileUpload.fromData(image, "alert.png")).complete());
    }

    @Override
    public String channelName() {
        return "Discord";
    }

    /** Discord needs a ready gateway connection before it can deliver anything. */
    @Override
    public boolean isConfigured() {
        return botService.getReadyJda() != null;
    }

    @Override
    public boolean sendText(String text) {
        if (text == null || text.isBlank()) {
            log.warn("Discord alert text was empty; message was not sent");
            return false;
        }
        return sendToLinkedUsers(user -> user.openPrivateChannel().complete()
                .sendMessage(text).complete());
    }

    @Override
    public boolean sendImage(String imageUrl) {
        if (imageUrl == null || imageUrl.isBlank()) return false;
        if (isPublicHttpsUrl(imageUrl)) {
            return sendToLinkedUsers(user -> user.openPrivateChannel().complete()
                    .sendMessageEmbeds(new EmbedBuilder().setImage(imageUrl).build()).complete());
        }
        // Discord cannot fetch a localhost/LAN URL, but the backend can: pull the
        // bytes and upload them as an attachment so snapshot alerts still carry
        // their picture without a public tunnel.
        return sendImageBytes(fetchImage(imageUrl));
    }

    private boolean sendToLinkedUsers(Function<User, ?> delivery) {
        JDA jda = botService.getReadyJda();
        if (jda == null) {
            log.warn("Discord bot is not ready; notification was not sent");
            return false;
        }

        List<String> userIds = userRepository.findAllDiscordUserIds();
        if (userIds.isEmpty()) {
            log.warn("No Discord users are linked; alert was not sent");
            return false;
        }

        int sent = 0;
        int failures = 0;
        for (String userId : userIds) {
            if (userId == null || userId.isBlank()) {
                failures++;
                continue;
            }
            try {
                User user = jda.retrieveUserById(userId).complete();
                if (user == null) {
                    failures++;
                    continue;
                }
                delivery.apply(user);
                sent++;
            } catch (RuntimeException exception) {
                failures++;
                log.warn("Discord delivery failed for user {} ({})",
                        userId, exception.getClass().getSimpleName());
            }
        }
        if (failures > 0) log.warn("Discord delivery failed for {} linked user(s)", failures);
        return sent > 0;
    }

    private boolean isPublicHttpsUrl(String value) {
        if (value == null || value.isBlank()) return false;
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            return "https".equalsIgnoreCase(uri.getScheme()) && host != null && isPublicHost(host);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private boolean isPublicHost(String host) {
        String normalized = host.toLowerCase(java.util.Locale.ROOT);
        if (normalized.equals("localhost") || normalized.endsWith(".localhost")
                || normalized.endsWith(".local") || normalized.endsWith(".lan")
                || normalized.endsWith(".internal")) {
            return false;
        }
        String address = normalized.replace("[", "").replace("]", "");
        if (!address.matches("[0-9.]+") && !address.contains(":")) return true;
        try {
            var ip = java.net.InetAddress.getByName(address);
            return !ip.isAnyLocalAddress() && !ip.isLoopbackAddress()
                    && !ip.isLinkLocalAddress() && !ip.isSiteLocalAddress();
        } catch (java.net.UnknownHostException exception) {
            return false;
        }
    }
}
