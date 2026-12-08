package com.derekgelvez.user.security;

import java.util.UUID;

/** The principal placed in the SecurityContext after a valid access token. */
public record AuthenticatedUser(UUID id, String email) {
}
