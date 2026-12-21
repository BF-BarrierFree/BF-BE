package com.barrierfree.bf.place.service;

import com.barrierfree.bf.global.exception.CustomException;
import com.barrierfree.bf.global.exception.ErrorCode;
import com.barrierfree.bf.place.domain.PlaceCategory;
import com.barrierfree.bf.place.dto.PlaceSearchHistoryResponse;
import com.barrierfree.bf.place.repository.PlaceSearchHistoryJdbcRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PlaceSearchHistoryService {

  private static final int DEFAULT_HISTORY_SIZE = 10;
  private static final int MAX_HISTORY_SIZE = 50;

  private final PlaceSearchHistoryJdbcRepository repository;

  public void save(
      Long userId,
      String keyword,
      PlaceCategory category,
      Double latitude,
      Double longitude,
      Integer radius) {
    if (userId == null || keyword == null || keyword.isBlank()) {
      return;
    }
    repository.save(userId, keyword.trim(), category, latitude, longitude, radius);
  }

  public PlaceSearchHistoryResponse getRecent(Long userId, Integer size) {
    if (userId == null) {
      return new PlaceSearchHistoryResponse(List.of());
    }
    int normalizedSize = normalizeSize(size);
    return new PlaceSearchHistoryResponse(repository.findRecentByUserId(userId, normalizedSize));
  }

  public void delete(Long userId, Long historyId) {
    if (userId == null) {
      throw new CustomException(ErrorCode.HANDLE_ACCESS_DENIED);
    }
    if (historyId == null || historyId < 1) {
      throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
    }
    repository.deleteByIdAndUserId(historyId, userId);
  }

  public void deleteAll(Long userId) {
    if (userId == null) {
      throw new CustomException(ErrorCode.HANDLE_ACCESS_DENIED);
    }
    repository.deleteAllByUserId(userId);
  }

  private int normalizeSize(Integer size) {
    if (size == null) {
      return DEFAULT_HISTORY_SIZE;
    }
    if (size < 1) {
      return DEFAULT_HISTORY_SIZE;
    }
    return Math.min(size, MAX_HISTORY_SIZE);
  }
}
