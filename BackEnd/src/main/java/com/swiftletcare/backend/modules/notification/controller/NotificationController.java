package com.swiftletcare.backend.modules.notification.controller;

import com.swiftletcare.backend.modules.notification.service.AlertNotifier;
import com.swiftletcare.backend.modules.notification.service.TelegramNotificationService;
import com.swiftletcare.backend.modules.notification.service.TelegramLinkService;
import com.swiftletcare.backend.modules.notification.service.DiscordNotificationService;
import com.swiftletcare.backend.modules.notification.service.DiscordLinkService;
import com.swiftletcare.backend.modules.auth.security.UserDetailsImpl;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/notification")
@CrossOrigin(origins = "*")
public class NotificationController {
    private final TelegramNotificationService telegramService;
    private final TelegramLinkService telegramLinkService;
    private final DiscordLinkService discordLinkService;
    private final DiscordNotificationService discordService;
    private final com.swiftletcare.backend.modules.notification.service.DiscordBotService discordBotService;

    public NotificationController(TelegramNotificationService telegramService,
                                  TelegramLinkService telegramLinkService,
                                  DiscordLinkService discordLinkService,
                                  DiscordNotificationService discordService,
                                  com.swiftletcare.backend.modules.notification.service.DiscordBotService discordBotService) {
        this.telegramService = telegramService;
        this.telegramLinkService = telegramLinkService;
        this.discordLinkService = discordLinkService;
        this.discordService = discordService;
        this.discordBotService = discordBotService;
    }

    /**
     * Sends a test alert so an operator can confirm a channel works end to end.
     *
     * @param channel {@code telegram}, {@code discord} or {@code all} (default)
     */
    @PostMapping("/test-alert")
    public ResponseEntity<?> testAlert(@RequestParam String message, @RequestParam String imageUrl,
                                       @RequestParam(defaultValue = "all") String channel) {
        List<AlertNotifier> targets = switch (channel.toLowerCase(Locale.ROOT)) {
            case "telegram" -> List.of(telegramService);
            case "discord" -> List.<AlertNotifier>of(discordService);
            case "all" -> List.<AlertNotifier>of(telegramService, discordService);
            default -> null;
        };
        if (targets == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", "Unknown channel; use telegram, discord or all"));
        }

        Map<String, Boolean> results = new LinkedHashMap<>();
        for (AlertNotifier target : targets) {
            results.put(target.channelName(), target.sendAlertWithImage(message, imageUrl));
        }

        boolean delivered = results.containsValue(true);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", delivered);
        body.put("channels", results);
        body.put("message", delivered
                ? "At least one channel accepted the alert"
                : "No channel accepted the alert");
        return delivered
                ? ResponseEntity.ok(body)
                : ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(body);
    }

    @GetMapping("/telegram/link-status")
    public ResponseEntity<?> getTelegramLinkStatus(@AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(java.util.Map.of("linked", telegramLinkService.isLinked(user.getId())));
    }

    @PostMapping("/telegram/link-code")
    public ResponseEntity<?> createTelegramLinkCode(@AuthenticationPrincipal UserDetailsImpl user) {
        String code = telegramLinkService.createLinkCode(user.getId());
        return ResponseEntity.ok(java.util.Map.of(
                "code", code,
                "expiresInSeconds", TelegramLinkService.LINK_CODE_TTL_SECONDS));
    }

    @DeleteMapping("/telegram/link")
    public ResponseEntity<?> unlinkTelegram(@AuthenticationPrincipal UserDetailsImpl user) {
        telegramLinkService.unlinkUser(user.getId());
        return ResponseEntity.ok(java.util.Map.of("linked", false));
    }

    /**
     * Tells the Discord panel whether the bot is actually online and how to add it
     * to a server. Without this the UI offers a link code that no bot can redeem.
     */
    @GetMapping("/discord/status")
    public ResponseEntity<?> getDiscordStatus() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("botReady", discordService.isConfigured());
        body.put("inviteUrl", discordBotService.getInviteUrl());
        return ResponseEntity.ok(body);
    }

    @GetMapping("/discord/link-status")
    public ResponseEntity<?> getDiscordLinkStatus(@AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(java.util.Map.of("linked", discordLinkService.isLinked(user.getId())));
    }

    /**
     * Sets the Discord bot token from the web UI and reconnects the bot.
     *
     * <p>Admin only: the token controls the bot for the whole deployment. The
     * token is never echoed back, only whether the bot came online.
     */
    @PostMapping("/discord/token")
    public ResponseEntity<?> setDiscordToken(@AuthenticationPrincipal UserDetailsImpl user,
                                             @RequestBody Map<String, String> body) {
        boolean admin = user.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()) || "ADMIN".equals(a.getAuthority()));
        if (!admin) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("success", false, "message", "Chi quan tri vien duoc cau hinh bot Discord"));
        }
        String token = body == null ? null : body.get("token");
        if (token == null || token.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("success", false, "message", "Token khong duoc de trong"));
        }
        boolean connected = discordBotService.applyToken(token);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", connected);
        result.put("botReady", connected);
        result.put("message", connected
                ? "Bot Discord da ket noi"
                : "Khong ket noi duoc: kiem tra lai token hoac ket noi mang");
        return connected ? ResponseEntity.ok(result) : ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(result);
    }

    @PostMapping("/discord/link-code")
    public ResponseEntity<?> createDiscordLinkCode(@AuthenticationPrincipal UserDetailsImpl user) {
        String code = discordLinkService.createLinkCode(user.getId());
        return ResponseEntity.ok(java.util.Map.of(
                "code", code,
                "expiresInSeconds", DiscordLinkService.LINK_CODE_TTL_SECONDS));
    }

    /**
     * Tells the UI which channels can actually deliver right now. Telegram needs a
     * bot token plus a public webhook, so on a local install it is unavailable and
     * showing its link panel would only confuse people into chasing a broken flow.
     */
    @GetMapping("/channels")
    public ResponseEntity<?> availableChannels() {
        Map<String, Object> channels = new LinkedHashMap<>();
        channels.put("telegram", telegramService.isConfigured());
        channels.put("discord", discordService.isConfigured());
        return ResponseEntity.ok(channels);
    }

    @DeleteMapping("/discord/link")
    public ResponseEntity<?> unlinkDiscord(@AuthenticationPrincipal UserDetailsImpl user) {
        discordLinkService.unlinkUser(user.getId());
        return ResponseEntity.ok(java.util.Map.of("linked", false));
    }
}