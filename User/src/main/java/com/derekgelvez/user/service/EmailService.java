package com.derekgelvez.user.service;

import com.derekgelvez.user.config.AppProperties;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Sends codes asynchronously. Because sending happens off the request thread, every
 * signup/reset response takes the same time whether or not an email went out, which
 * keeps response timing from revealing whether an account exists. The email body holds
 * only the code: no user-supplied text, so nothing can be injected into the HTML.
 */
@Service
public class EmailService {
    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    private final JavaMailSender mailSender;
    private final String from;

    public EmailService(JavaMailSender mailSender, AppProperties properties) {
        this.mailSender = mailSender;
        this.from = properties.mail().from();
    }

    @Async
    public void sendVerificationCode(String to, String code) {
        send(to, "Your Heads Up verification code",
                "Enter this code in the app to verify your email:", code,
                "If you didn't create an account, you can ignore this email.");
    }

    @Async
    public void sendPasswordResetCode(String to, String code) {
        send(to, "Your Heads Up password reset code",
                "Enter this code in the app to reset your password:", code,
                "If you didn't ask to reset your password, you can ignore this email. Your password has not changed.");
    }

    private void send(String to, String subject, String intro, String code, String footer) {
        if (!code.matches("\\d{6}")) {
            throw new IllegalArgumentException("code");
        }
        String text = intro + "\n\n" + code + "\n\nThis code expires in 15 minutes.\n\n" + footer;
        String html = "<html><body><p>" + intro + "</p><p style=\"font-size:24px\"><strong>" + code
                + "</strong></p><p>This code expires in 15 minutes.</p><p>" + footer + "</p></body></html>";
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(text, html);
            mailSender.send(message);
        } catch (MessagingException | MailException e) {
            // Don't log the address or the code.
            log.warn("email send failed: {}", e.getClass().getSimpleName());
        }
    }
}
