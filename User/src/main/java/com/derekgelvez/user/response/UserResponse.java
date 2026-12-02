package com.derekgelvez.user.response;

import com.derekgelvez.user.model.User;

/** Public view of a user. Never return the User entity itself from a controller. */
public record UserResponse(String username, String email) {
    public static UserResponse from(User user) {
        return new UserResponse(user.getUsername(), user.getEmail());
    }
}
