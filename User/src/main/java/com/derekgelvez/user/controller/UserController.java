package com.derekgelvez.user.controller;

import com.derekgelvez.user.repository.UserRepository;
import com.derekgelvez.user.response.MessageResponse;
import com.derekgelvez.user.response.UserResponse;
import com.derekgelvez.user.service.UserService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RequestMapping("/users")
@RestController
public class UserController {
    private final UserService userService;
    private final UserRepository userRepository;
    public UserController(UserService userService, UserRepository userRepository) {
        this.userService = userService;
        this.userRepository = userRepository;
    }

    @GetMapping("/me")
    public ResponseEntity<UserResponse> authenticatedUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        UserResponse currentUser = userRepository.findByEmail(authentication.getName())
                .map(UserResponse::from)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        return ResponseEntity.ok(currentUser);
    }

    /** In-app account deletion (App Store Review Guideline 5.1.1(v)). Deletes only the caller's own account. */
    @DeleteMapping("/me")
    public ResponseEntity<MessageResponse> deleteAuthenticatedUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        userService.deleteAccount(authentication.getName());
        return ResponseEntity.ok(new MessageResponse("Account deleted"));
    }
}
