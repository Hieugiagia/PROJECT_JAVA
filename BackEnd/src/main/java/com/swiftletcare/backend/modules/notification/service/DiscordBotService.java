package com.swiftletcare.backend.modules.notification.service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.events.guild.GuildJoinEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.entities.channel.ChannelType;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.requests.GatewayIntent;
import javax.annotation.Nonnull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class DiscordBotService extends ListenerAdapter {
    private static final Logger log = LoggerFactory.getLogger(DiscordBotService.class);
    private final DiscordLinkService linkService;
    private final Environment environment;
    private final AtomicBoolean ready = new AtomicBoolean();
    private volatile String botToken;
    private volatile JDA jda;

    public DiscordBotService(@Value("${discord.bot.token:}") String botToken,
                             DiscordLinkService linkService,
                             Environment environment) {
        this.botToken = botToken;
        this.linkService = linkService;
        this.environment = environment;
    }

    @PostConstruct
    public void start() {
        if (environment.acceptsProfiles(Profiles.of("test"))) {
            log.info("Discord bot is disabled for the test profile");
            return;
        }
        if (botToken == null || botToken.isBlank()) {
            log.warn("Discord bot token is not configured; Discord notifications are disabled");
            return;
        }
        connect();
    }

    /** Connects (or reconnects) the bot with the current token; never throws. */
    private void connect() {
        try {
            jda = JDABuilder.createDefault(botToken,
                            GatewayIntent.GUILD_MESSAGES,
                            GatewayIntent.DIRECT_MESSAGES)
                    .setActivity(Activity.playing("SwiftletCare alerts"))
                    .addEventListeners(this)
                    .build();
        } catch (RuntimeException exception) {
            // A bad token or a Discord outage must not stop the backend from serving
            // telemetry, device control and Telegram alerts.
            jda = null;
            log.error("Could not start the Discord bot; Discord alerts are disabled ({})",
                    exception.getClass().getSimpleName(), exception);
        }
    }

    /**
     * Applies a token entered in the web UI and reconnects the bot immediately.
     *
     * <p>The token is held in memory only: the UI flow exists so a member can get
     * the bot online without editing {@code BackEnd/.env}, which is git-ignored and
     * therefore empty on a fresh clone.
     *
     * @return true when the bot accepted the token and came online
     */
    public synchronized boolean applyToken(String token) {
        if (token == null || token.isBlank()) return false;
        String trimmed = token.trim();
        if (trimmed.equals(botToken) && getReadyJda() != null) return true;
        stop();
        botToken = trimmed;
        connect();
        // JDA connects asynchronously; give it a moment so the UI can report a result.
        for (int i = 0; i < 100 && !ready.get(); i++) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return ready.get();
    }

    /** True when a token is present, without exposing the token itself. */
    public boolean hasToken() {
        return botToken != null && !botToken.isBlank();
    }

    @Override
    public void onReady(@Nonnull ReadyEvent event) {
        ready.set(true);
        event.getJDA().getGuilds().forEach(this::registerGuildCommands);
    }

    @Override
    public void onGuildJoin(@Nonnull GuildJoinEvent event) {
        registerGuildCommands(event.getGuild());
    }

    private void registerGuildCommands(Guild guild) {
        guild.updateCommands().addCommands(
                Commands.slash("link", "Link your SwiftletCare account")
                        .addOption(OptionType.STRING, "code", "One-time code from SwiftletCare", true),
                Commands.slash("unlink", "Stop receiving SwiftletCare Discord alerts")
        ).queue(
                ignored -> log.info("Discord slash commands registered for server {}", guild.getName()),
                failure -> log.error("Could not register Discord slash commands for server {}",
                        guild.getName(), failure)
        );
    }

    @Override
    public void onSlashCommandInteraction(@Nonnull SlashCommandInteractionEvent event) {
        String discordUserId = event.getUser().getId();
        switch (event.getName()) {
            case "link" -> link(event, discordUserId);
            case "unlink" -> unlink(event, discordUserId);
            default -> log.debug("Ignoring unsupported Discord slash command {}", event.getName());
        }
    }

    @Override
    public void onMessageReceived(@Nonnull MessageReceivedEvent event) {
        if (event.getAuthor().isBot()) return;

        boolean directMessage = event.isFromType(ChannelType.PRIVATE);
        boolean mentionsBot = event.getMessage().getMentions().getUsers().stream()
                .anyMatch(user -> user.getId().equals(event.getJDA().getSelfUser().getId()));
        if (!directMessage && !mentionsBot) return;

        event.getChannel().sendMessage(
                "Để liên kết SwiftletCare: vào web tạo mã liên kết, sau đó dùng lệnh `/link` "
                        + "trong server và nhập mã vào trường `code`. Không gửi mã liên kết "
                        + "thành tin nhắn thường. Xác nhận liên kết chỉ hiển thị với bạn.")
                .queue(
                        ignored -> {},
                        failure -> log.warn("Could not send Discord link instructions ({})",
                                failure.getClass().getSimpleName())
                );
    }

    private void link(SlashCommandInteractionEvent event, String discordUserId) {
        var codeOption = event.getOption("code");
        if (codeOption == null) {
            reply(event, "Thiếu mã liên kết. Hãy tạo mã mới trong SwiftletCare rồi thử lại.");
            return;
        }
        String code = codeOption.getAsString();
        try {
            String reply = linkService.linkUser(code, discordUserId)
                    ? "Đã liên kết SwiftletCare. Cảnh báo sẽ được gửi riêng cho bạn qua Discord DM."
                    : "Mã không hợp lệ hoặc đã hết hạn. Hãy tạo mã mới trong SwiftletCare.";
            reply(event, reply);
        } catch (DiscordUserAlreadyLinkedException exception) {
            reply(event, "Tài khoản Discord này đã được liên kết với một tài khoản SwiftletCare khác.");
        }
    }

    private void unlink(SlashCommandInteractionEvent event, String discordUserId) {
        boolean unlinked = linkService.unlinkDiscordUser(discordUserId);
        reply(event, unlinked
                ? "Đã ngắt liên kết. Bạn sẽ không nhận cảnh báo SwiftletCare qua Discord nữa."
                : "Tài khoản Discord này chưa được liên kết với SwiftletCare.");
    }

    private void reply(SlashCommandInteractionEvent event, @Nonnull String message) {
        event.reply(message).setEphemeral(true).queue(
                ignored -> {},
                failure -> log.warn("Could not reply to Discord slash command ({})",
                        failure.getClass().getSimpleName())
        );
    }

    public JDA getReadyJda() {
        return ready.get() ? jda : null;
    }

    /**
     * Invite link for the bot, built from the token so no extra config is needed.
     *
     * <p>A Discord bot token starts with the base64url-encoded application id, so
     * the id can be recovered locally. Without this link a new member has no way
     * to get the bot into their server and {@code /link} never becomes available.
     *
     * @return the OAuth2 invite URL, or {@code null} when no usable token is set
     */
    public String getInviteUrl() {
        String applicationId = applicationId();
        if (applicationId == null) return null;
        // 2048 = Send Messages; the slash commands come from the commands scope.
        return "https://discord.com/oauth2/authorize?client_id=" + applicationId
                + "&scope=bot%20applications.commands&permissions=2048";
    }

    private String applicationId() {
        if (botToken == null || botToken.isBlank()) return null;
        String encoded = botToken.split("\\.", 2)[0];
        try {
            String padded = encoded + "=".repeat((4 - encoded.length() % 4) % 4);
            String id = new String(java.util.Base64.getUrlDecoder().decode(padded),
                    java.nio.charset.StandardCharsets.UTF_8);
            return id.matches("\\d{5,}") ? id : null;
        } catch (IllegalArgumentException exception) {
            log.warn("Discord bot token is malformed; invite link is unavailable");
            return null;
        }
    }

    @PreDestroy
    public void stop() {
        ready.set(false);
        JDA current = jda;
        if (current != null) current.shutdown();
    }
}
