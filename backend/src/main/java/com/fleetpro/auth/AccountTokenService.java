package com.fleetpro.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.audit.AuditService;
import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.organization.OrganizationRepository;

/**
 * One-time account links: invitations (a new user chooses their own password) and password resets. The token is
 * random (256 bits), shown once and stored only as a SHA-256 hash. A newer link of the same kind replaces older
 * ones; using a link ends all other links and sessions of that user.
 *
 * <p>Links put in emails use only the configured {@code fleetpro.public-url}, never the request's Host header, so a
 * forged Host cannot redirect a reset link. Self-service "forgot password" therefore works only when SMTP and the
 * public URL are configured; otherwise an administrator creates the reset link.
 */
@Service
@Transactional
public class AccountTokenService {

    private static final Logger log = LoggerFactory.getLogger(AccountTokenService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    static final Duration INVITE_VALIDITY = Duration.ofDays(7);
    static final Duration ADMIN_RESET_VALIDITY = Duration.ofHours(24);
    static final Duration SELF_RESET_VALIDITY = Duration.ofHours(1);
    private static final int FORGOT_PER_WINDOW = 5;
    private static final Duration FORGOT_WINDOW = Duration.ofMinutes(15);

    public enum Purpose { INVITE, RESET }

    /** A link just created. {@code link} is null when no public URL is configured; then the token is returned. */
    public record IssuedLink(Purpose purpose, String token, String link, OffsetDateTime expiresAt, boolean emailed) {
    }

    public record LinkInfo(Purpose purpose, String username, String fullName, String organizationName,
            OffsetDateTime expiresAt) {
    }

    private final JdbcTemplate jdbc;
    private final AppUserRepository users;
    private final OrganizationRepository organizations;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;
    private final ObjectProvider<JavaMailSender> mail;
    private final String mailFrom;
    private final String publicUrl;
    private final Map<String, long[]> forgotAttempts = new ConcurrentHashMap<>();

    public AccountTokenService(JdbcTemplate jdbc, AppUserRepository users, OrganizationRepository organizations,
            PasswordEncoder passwordEncoder, AuditService audit, ObjectProvider<JavaMailSender> mail,
            @Value("${fleetpro.mail-from:${fleetpro.alerts.mail-from:}}") String mailFrom,
            @Value("${fleetpro.public-url:}") String publicUrl) {
        this.jdbc = jdbc;
        this.users = users;
        this.organizations = organizations;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.mail = mail;
        this.mailFrom = mailFrom == null ? "" : mailFrom.trim();
        this.publicUrl = publicUrl == null ? "" : publicUrl.trim().replaceAll("/+$", "");
    }

    /** True when links can be emailed (SMTP sender, From address and public URL all configured). */
    public boolean emailAvailable() {
        return !mailFrom.isEmpty() && !publicUrl.isEmpty() && mail.getIfAvailable() != null;
    }

    /** Creates a link for a user and emails it when possible. Older unused links of the same kind stop working. */
    public IssuedLink issue(AppUser user, Purpose purpose, String actor) {
        Duration validity = purpose == Purpose.INVITE ? INVITE_VALIDITY : ADMIN_RESET_VALIDITY;
        IssuedLink link = create(user, purpose, validity, actor);
        boolean emailed = sendLink(user, link);
        audit.record(user.getOrganizationId(), actor, purpose == Purpose.INVITE ? "USER_INVITE" : "PASSWORD_RESET_LINK",
                "User", user.getId(), (purpose == Purpose.INVITE ? "Invitation" : "Password reset link")
                        + " created for " + user.getUsername() + (emailed ? " and emailed" : ""), null);
        return new IssuedLink(link.purpose(), link.token(), link.link(), link.expiresAt(), emailed);
    }

    private IssuedLink create(AppUser user, Purpose purpose, Duration validity, String actor) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        jdbc.update("UPDATE account_token SET used_at = ? WHERE user_id = ? AND purpose = ? AND used_at IS NULL",
                Timestamp.from(now.toInstant()), user.getId(), purpose.name());
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        OffsetDateTime expires = now.plus(validity);
        jdbc.update("INSERT INTO account_token (organization_id, user_id, purpose, token_hash, expires_at, created_by, "
                + "created_at) VALUES (?, ?, ?, ?, ?, ?, ?)", user.getOrganizationId(), user.getId(), purpose.name(),
                hash(token), Timestamp.from(expires.toInstant()), actor, Timestamp.from(now.toInstant()));
        String link = publicUrl.isEmpty() ? null : publicUrl + "/#/" + (purpose == Purpose.INVITE ? "invite" : "reset")
                + "?token=" + token;
        return new IssuedLink(purpose, token, link, expires, false);
    }

    /** What a valid, unused link is for. Unknown, used and expired links all give the same 404. */
    @Transactional(readOnly = true)
    public LinkInfo inspect(String token) {
        Row row = find(token);
        AppUser user = users.findById(row.userId()).orElseThrow(this::invalid);
        String org = organizations.findById(row.organizationId()).map(o -> o.getName()).orElse(null);
        return new LinkInfo(row.purpose(), user.getUsername(), user.getFullName(), org, row.expiresAt());
    }

    /** Sets the password through a link. Ends all other links and every session of the user. */
    public String complete(String token, String newPassword, String fullName) {
        Row row = find(token);
        AppUser user = users.findById(row.userId()).orElseThrow(this::invalid);
        if (!user.isEnabled()) {
            throw new BadRequestException("This account is deactivated. Contact your administrator.");
        }
        PasswordPolicy.check(newPassword);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        if (row.purpose() == Purpose.INVITE) {
            user.setInvitationPending(false);
            if (fullName != null && !fullName.isBlank()) {
                user.setFullName(fullName.trim().length() > 150 ? fullName.trim().substring(0, 150) : fullName.trim());
            }
        }
        user.invalidateSessions();
        jdbc.update("UPDATE account_token SET used_at = ? WHERE user_id = ? AND used_at IS NULL",
                Timestamp.from(Instant.now()), user.getId());
        audit.record(user.getOrganizationId(), user.getUsername(),
                row.purpose() == Purpose.INVITE ? "INVITE_ACCEPTED" : "PASSWORD_RESET", "User", user.getId(),
                row.purpose() == Purpose.INVITE ? "Invitation accepted" : "Password reset through a link", null);
        return user.getUsername();
    }

    /**
     * Self-service reset: emails a 1-hour link if the username or email matches exactly one active account. The
     * answer never says whether an account exists. Limited per address.
     */
    public void forgot(String usernameOrEmail, String address) {
        if (!emailAvailable() || usernameOrEmail == null || usernameOrEmail.isBlank()
                || usernameOrEmail.length() > 150 || !allowForgot(address)) {
            return;
        }
        String q = usernameOrEmail.trim().toLowerCase(Locale.ROOT);
        List<AppUser> matches = users.findByUsernameIgnoreCase(q).map(List::of)
                .orElseGet(() -> users.findByEmailIgnoreCase(q));
        if (matches.size() != 1) {
            return;
        }
        AppUser user = matches.getFirst();
        if (!user.isEnabled() || user.getEmail() == null || user.getEmail().isBlank()
                || !organizations.findById(user.getOrganizationId()).map(o -> o.isActive()).orElse(false)) {
            return;
        }
        IssuedLink link = create(user, Purpose.RESET, SELF_RESET_VALIDITY, user.getUsername());
        boolean sent = sendLink(user, link);
        audit.record(user.getOrganizationId(), user.getUsername(), "PASSWORD_RESET_REQUEST", "User", user.getId(),
                "Password reset requested" + (sent ? " (emailed)" : " (email failed)"), null);
    }

    private boolean allowForgot(String address) {
        long now = System.currentTimeMillis();
        String key = address == null ? "?" : address;
        long[] entry = forgotAttempts.compute(key, (k, v) -> {
            if (v == null || now - v[0] > FORGOT_WINDOW.toMillis()) {
                return new long[] { now, 1 };
            }
            v[1]++;
            return v;
        });
        if (forgotAttempts.size() > 10_000) {
            forgotAttempts.entrySet().removeIf(e -> now - e.getValue()[0] > FORGOT_WINDOW.toMillis());
        }
        return entry[1] <= FORGOT_PER_WINDOW;
    }

    private boolean sendLink(AppUser user, IssuedLink link) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null || mailFrom.isEmpty() || link.link() == null || user.getEmail() == null
                || user.getEmail().isBlank()) {
            return false;
        }
        String org = organizations.findById(user.getOrganizationId()).map(o -> o.getName()).orElse("FleetPro");
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(mailFrom);
        msg.setTo(user.getEmail());
        if (link.purpose() == Purpose.INVITE) {
            msg.setSubject("You are invited to " + org + " on FleetPro");
            msg.setText("Hello" + (user.getFullName() == null ? "" : " " + user.getFullName()) + ",\n\n"
                    + "You have been invited to " + org + " on FleetPro. Your username is " + user.getUsername()
                    + ".\nChoose your password here (the link works once and expires in 7 days):\n\n" + link.link()
                    + "\n\nIf you did not expect this, ignore this email.\n");
        } else {
            msg.setSubject("Reset your FleetPro password");
            msg.setText("Hello,\n\nA password reset was requested for the FleetPro user " + user.getUsername()
                    + ".\nChoose a new password here (the link works once):\n\n" + link.link()
                    + "\n\nIf you did not ask for this, ignore this email; your password stays the same.\n");
        }
        try {
            sender.send(msg);
            return true;
        } catch (RuntimeException e) {
            log.warn("Account email could not be sent ({})", e.getClass().getSimpleName());
            return false;
        }
    }

    private record Row(long userId, long organizationId, Purpose purpose, OffsetDateTime expiresAt) {
    }

    private Row find(String token) {
        if (token == null || token.length() < 20 || token.length() > 100) {
            throw invalid();
        }
        List<Row> rows = jdbc.query("SELECT user_id, organization_id, purpose, expires_at FROM account_token "
                + "WHERE token_hash = ? AND used_at IS NULL AND expires_at > ?",
                (rs, i) -> new Row(rs.getLong("user_id"), rs.getLong("organization_id"),
                        Purpose.valueOf(rs.getString("purpose")),
                        rs.getTimestamp("expires_at").toInstant().atOffset(ZoneOffset.UTC)),
                hash(token), Timestamp.from(Instant.now()));
        if (rows.isEmpty()) {
            throw invalid();
        }
        return rows.getFirst();
    }

    private NotFoundException invalid() {
        return new NotFoundException("This link is not valid any more. Ask your administrator for a new one.");
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
