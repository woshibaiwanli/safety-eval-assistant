package com.sae.auth.api.dto;

public record ChangePasswordRequest(String oldPassword, String newPassword) {
}
