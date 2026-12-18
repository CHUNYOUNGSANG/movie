package io.github.chunyoungsang.moviebot.domain.notification.dto;

import java.time.LocalDate;

/**
 * branchName 은 필수, screenTypeName 은 optional — null 이면 전체 관.
 */
public record NotificationRegisterRequest(
        String chatId,
        String movieTitle,
        String brand,          // CGV (optional, 기본 CGV)
        String branchName,     // 영등포 (필수)
        String screenTypeName, // IMAX (optional)
        LocalDate targetDate
) {}