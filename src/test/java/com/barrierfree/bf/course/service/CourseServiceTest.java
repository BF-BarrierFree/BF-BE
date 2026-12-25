package com.barrierfree.bf.course.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.barrierfree.bf.course.dto.CourseCreateRequest;
import com.barrierfree.bf.course.dto.CourseResponse;
import com.barrierfree.bf.course.dto.CourseUpdateRequest;
import com.barrierfree.bf.course.entity.Course;
import com.barrierfree.bf.course.entity.CoursePlace;
import com.barrierfree.bf.course.repository.CourseRepository;
import com.barrierfree.bf.global.enums.Role;
import com.barrierfree.bf.global.exception.CustomException;
import com.barrierfree.bf.global.exception.ErrorCode;
import com.barrierfree.bf.place.domain.PlaceCategory;
import com.barrierfree.bf.place.entity.SavedPlace;
import com.barrierfree.bf.place.entity.SavedPlaceList;
import com.barrierfree.bf.place.repository.SavedPlaceRepository;
import com.barrierfree.bf.route.service.OrsRouteService;
import com.barrierfree.bf.user.entity.User;
import com.barrierfree.bf.user.repository.UserRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

class CourseServiceTest {

  private final CourseRepository courseRepository = Mockito.mock(CourseRepository.class);
  private final SavedPlaceRepository savedPlaceRepository =
      Mockito.mock(SavedPlaceRepository.class);
  private final UserRepository userRepository = Mockito.mock(UserRepository.class);
  private final OrsRouteService orsRouteService = Mockito.mock(OrsRouteService.class);
  private final CourseService service =
      new CourseService(courseRepository, savedPlaceRepository, userRepository, orsRouteService);

  @Test
  void rejectsSavedPlaceNotOwnedByRequestingUser() {
    User requestingUser =
        User.builder().socialId("kakao-1").nickname("requester").role(Role.USER).build();
    User otherUser = User.builder().socialId("kakao-2").nickname("other").role(Role.USER).build();
    SavedPlace foreignPlace =
        new SavedPlace(
            new SavedPlaceList(otherUser, "다른 사용자의 목록"),
            "place-1",
            "서울역",
            PlaceCategory.TRANSPORTATION,
            true,
            "서울 중구",
            37.5546788,
            126.9706069,
            null);

    when(userRepository.findByIdAndIsDeletedFalse(1L)).thenReturn(Optional.of(requestingUser));
    when(savedPlaceRepository.findById(11L)).thenReturn(Optional.of(foreignPlace));
    when(savedPlaceRepository.findByIdAndPlaceListUserId(11L, 1L)).thenReturn(Optional.empty());

    assertThatThrownBy(
            () -> service.createCourse(1L, new CourseCreateRequest("서울 코스", List.of(11L))))
        .isInstanceOfSatisfying(
            CustomException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SAVED_PLACE_NOT_FOUND));

    verify(savedPlaceRepository).findByIdAndPlaceListUserId(11L, 1L);
    verify(savedPlaceRepository, never()).findById(11L);
    verify(courseRepository, never()).save(any(Course.class));
  }

  @Test
  void updatesAiGeneratedCourseUsingExistingCoursePlaceSnapshotsAndReusesUnchangedLegDistance() {
    User owner = User.builder().socialId("kakao-1").nickname("owner").role(Role.USER).build();
    Course aiCourse = Course.builder().user(owner).title("기존 AI 코스").isAiGenerated(true).build();
    CoursePlace stop1 =
        CoursePlace.builder()
            .sequence(0)
            .originalPlaceId("google-1")
            .name("경복궁")
            .category(PlaceCategory.TOUR_CULTURE)
            .address("서울 종로구")
            .latitude(37.5796)
            .longitude(126.9770)
            .distanceToNext("650m")
            .movingTip("휠체어 출입구·엘리베이터 이용 가능")
            .build();
    CoursePlace stop2 =
        CoursePlace.builder()
            .sequence(1)
            .originalPlaceId("google-2")
            .name("삼청동 카페")
            .category(PlaceCategory.CAFE)
            .address("서울 종로구")
            .latitude(37.5826)
            .longitude(126.9830)
            .distanceToNext(null)
            .movingTip("이전 장소와 가까워 여유롭게 쉬어가기 좋은 카페")
            .build();
    ReflectionTestUtils.setField(stop1, "id", 101L);
    ReflectionTestUtils.setField(stop2, "id", 102L);
    aiCourse.addPlace(stop1);
    aiCourse.addPlace(stop2);

    when(courseRepository.findByIdAndUserIdWithPlaces(5L, 1L)).thenReturn(Optional.of(aiCourse));
    when(savedPlaceRepository.findByIdAndPlaceListUserId(101L, 1L)).thenReturn(Optional.empty());
    when(savedPlaceRepository.findByIdAndPlaceListUserId(102L, 1L)).thenReturn(Optional.empty());

    CourseResponse updated =
        service.updateCourse(1L, 5L, new CourseUpdateRequest("수정된 AI 코스", List.of(101L, 102L)));

    assertThat(updated.title()).isEqualTo("수정된 AI 코스");
    assertThat(updated.places()).hasSize(2);
    assertThat(updated.places().getFirst().name()).isEqualTo("경복궁");
    assertThat(updated.places().getFirst().distanceToNext()).isEqualTo("650m");
    assertThat(updated.places().getFirst().recommendationReason()).isEqualTo("휠체어 출입구·엘리베이터 이용 가능");
    assertThat(updated.places().get(1).recommendationReason())
        .isEqualTo("이전 장소와 가까워 여유롭게 쉬어가기 좋은 카페");
    verify(orsRouteService, never())
        .getWheelchairRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble());
  }

  @Test
  void replacesStaleProximityReasonWhenStopMovesToFirstPositionOnUpdate() {
    User owner = User.builder().socialId("kakao-1").nickname("owner").role(Role.USER).build();
    Course aiCourse = Course.builder().user(owner).title("기존 AI 코스").isAiGenerated(true).build();
    CoursePlace stop1 =
        CoursePlace.builder()
            .sequence(0)
            .originalPlaceId("google-1")
            .name("경복궁")
            .category(PlaceCategory.TOUR_CULTURE)
            .latitude(37.5796)
            .longitude(126.9770)
            .distanceToNext("650m")
            .movingTip("휠체어 출입구·엘리베이터 이용 가능")
            .build();
    CoursePlace stop2 =
        CoursePlace.builder()
            .sequence(1)
            .originalPlaceId("google-2")
            .name("삼청동 카페")
            .category(PlaceCategory.CAFE)
            .latitude(37.5826)
            .longitude(126.9830)
            .distanceToNext(null)
            .movingTip("이전 장소와 가까워 여유롭게 쉬어가기 좋은 카페")
            .build();
    ReflectionTestUtils.setField(stop1, "id", 101L);
    ReflectionTestUtils.setField(stop2, "id", 102L);
    aiCourse.addPlace(stop1);
    aiCourse.addPlace(stop2);

    when(courseRepository.findByIdAndUserIdWithPlaces(5L, 1L)).thenReturn(Optional.of(aiCourse));
    when(savedPlaceRepository.findByIdAndPlaceListUserId(101L, 1L)).thenReturn(Optional.empty());
    when(savedPlaceRepository.findByIdAndPlaceListUserId(102L, 1L)).thenReturn(Optional.empty());

    CourseResponse reordered =
        service.updateCourse(1L, 5L, new CourseUpdateRequest("순서 변경 코스", List.of(102L, 101L)));

    assertThat(reordered.places().getFirst().name()).isEqualTo("삼청동 카페");
    assertThat(reordered.places().getFirst().recommendationReason())
        .isEqualTo("이동 중 여유롭게 쉬어가기 좋은 카페");
    assertThat(reordered.places().get(1).recommendationReason()).isEqualTo("휠체어 출입구·엘리베이터 이용 가능");
  }
}
