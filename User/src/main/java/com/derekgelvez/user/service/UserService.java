package com.derekgelvez.user.service;

import com.derekgelvez.user.model.User;
import com.derekgelvez.user.repository.UserRepository;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {
    private final UserRepository userRepository;
    public UserService(UserRepository userRepository, EmailService emailService) {
        this.userRepository = userRepository;
    }

    /**
     * Permanently deletes the account identified by {@code email} and all server-side data tied to it.
     * Today every piece of account data (credentials, verification code) lives on the users row.
     * When a table that references users is added (e.g. synced reminders), delete its rows here first,
     * inside this same transaction, so deletion stays all-or-nothing.
     */
    @Transactional
    public void deleteAccount(String email) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        userRepository.delete(user);
    }
}
