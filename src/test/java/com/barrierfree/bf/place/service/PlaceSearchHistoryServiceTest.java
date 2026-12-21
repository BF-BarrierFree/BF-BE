package com.barrierfree.bf.place.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.barrierfree.bf.global.exception.CustomException;
import com.barrierfree.bf.global.exception.ErrorCode;
import com.barrierfree.bf.place.domain.PlaceCategory;
import com.barrierfree.bf.place.dto.PlaceSearchHistoryResponse;
import com.barrierfree.bf.place.repository.PlaceSearchHistoryJdbcRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class PlaceSearchHistoryServiceTest {

  private final PlaceSearchHistoryJdbcRepository repository =
      Mockito.mock(PlaceSearchHistoryJdbcRepository.class);
  private final PlaceSearchHistoryService service = new PlaceSearchHistoryService(repository);

  @Test
  void savesSearchHistoryScopedToAuthenticatedUser() {
    service.save(7L, "  롯데  ", PlaceCategory.ETC, 37.511, 127.098, 500);

    verify(repository).save(7L, "롯데", PlaceCategory.ETC, 37.511, 127.098, 500);
  }

  @Test
  void skipsSavingSearchHistoryForAnonymousUser() {
    service.save(null, "롯데", PlaceCategory.ETC, 37.511, 127.098, 500);

    verifyNoInteractions(repository);
  }

  @Test
  void deletesSearchHistoryScopedToOwner() {
    service.delete(7L, 1L);

    verify(repository).deleteByIdAndUserId(1L, 7L);
  }

  @Test
  void rejectsInvalidSearchHistoryId() {
    assertThatThrownBy(() -> service.delete(7L, 0L))
        .isInstanceOfSatisfying(
            CustomException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE));

    verify(repository, never()).deleteByIdAndUserId(0L, 7L);
  }

  @Test
  void rejectsUnauthenticatedDelete() {
    assertThatThrownBy(() -> service.delete(null, 1L))
        .isInstanceOfSatisfying(
            CustomException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.HANDLE_ACCESS_DENIED));
    assertThatThrownBy(() -> service.deleteAll(null))
        .isInstanceOfSatisfying(
            CustomException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.HANDLE_ACCESS_DENIED));
    verifyNoInteractions(repository);
  }

  @Test
  void deletesAllSearchHistoriesScopedToOwner() {
    service.deleteAll(7L);

    verify(repository).deleteAllByUserId(7L);
  }

  @Test
  void returnsRecentSearchHistoriesForAuthenticatedUser() {
    LocalDateTime searchedAt = LocalDateTime.of(2026, 9, 6, 16, 30);
    when(repository.findRecentByUserId(7L, 10))
        .thenReturn(
            List.of(
                new PlaceSearchHistoryResponse.SearchHistory(
                    1L,
                    "롯데",
                    PlaceCategory.ETC,
                    PlaceCategory.ETC.getLabel(),
                    37.511,
                    127.098,
                    500,
                    searchedAt)));

    PlaceSearchHistoryResponse response = service.getRecent(7L, null);

    assertThat(response.histories()).hasSize(1);
    assertThat(response.histories().getFirst().keyword()).isEqualTo("롯데");
    verify(repository).findRecentByUserId(7L, 10);
  }

  @Test
  void returnsEmptyHistoryForAnonymousUserWithoutQueryingSharedTable() {
    PlaceSearchHistoryResponse response = service.getRecent(null, 10);

    assertThat(response.histories()).isEmpty();
    verifyNoInteractions(repository);
  }
}
