package com.barrierfree.bf.course.service;

import com.barrierfree.bf.course.domain.RecommendationReasonGenerator;
import com.barrierfree.bf.course.dto.*;
import com.barrierfree.bf.course.entity.Course;
import com.barrierfree.bf.course.entity.CoursePlace;
import com.barrierfree.bf.course.repository.CourseRepository;
import com.barrierfree.bf.global.exception.CustomException;
import com.barrierfree.bf.global.exception.ErrorCode;
import com.barrierfree.bf.place.domain.PlaceCategory;
import com.barrierfree.bf.place.entity.SavedPlace;
import com.barrierfree.bf.place.repository.SavedPlaceRepository;
import com.barrierfree.bf.route.dto.WheelchairRouteResponse;
import com.barrierfree.bf.route.service.OrsRouteService;
import com.barrierfree.bf.user.entity.User;
import com.barrierfree.bf.user.repository.UserRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class CourseService {

  private final CourseRepository courseRepository;
  private final SavedPlaceRepository savedPlaceRepository;
  private final UserRepository userRepository;
  private final OrsRouteService orsRouteService;

  /** 사용자가 선택한 장소들을 기반으로 새로운 코스를 생성합니다. */
  @Transactional
  public CourseResponse createCourse(Long userId, CourseCreateRequest request) {
    User user = getUser(userId);

    // 1. 코스 엔티티 생성 (직접 생성이므로 isAiGenerated = false)
    Course course = Course.builder().user(user).title(request.title()).isAiGenerated(false).build();

    // 2. 전달받은 장소 ID 리스트를 순회하며 CoursePlace 스냅샷 생성 및 거리 계산
    buildCoursePlaces(userId, course, request.savedPlaceIds(), Map.of(), Map.of());

    // 3. 저장 및 반환
    Course savedCourse = courseRepository.save(course);
    return CourseResponse.from(savedCourse);
  }

  /** 유저의 모든 코스 목록을 최신순으로 조회합니다. */
  @Transactional(readOnly = true)
  public List<CourseResponse> getMyCourses(Long userId) {
    User user = getUser(userId);
    List<Course> courses = courseRepository.findAllByUserOrderByCreatedAtDesc(user);

    return courses.stream().map(CourseResponse::from).collect(Collectors.toList());
  }

  /** 특정 코스의 상세 정보를 조회합니다. */
  @Transactional(readOnly = true)
  public CourseResponse getCourseDetail(Long userId, Long courseId) {
    Course course =
        courseRepository
            .findByIdAndUserIdWithPlaces(courseId, userId)
            .orElseThrow(() -> new CustomException(ErrorCode.COURSE_NOT_FOUND));

    return CourseResponse.from(course);
  }

  /** 코스의 제목 및 장소 구성(순서 포함)을 수정합니다. */
  @Transactional
  public CourseResponse updateCourse(Long userId, Long courseId, CourseUpdateRequest request) {
    Course course =
        courseRepository
            .findByIdAndUserIdWithPlaces(courseId, userId)
            .orElseThrow(() -> new CustomException(ErrorCode.COURSE_NOT_FOUND));

    // 기존 AI 코스 장소나 기존 스냅샷을 유지·재정렬할 수 있도록 기존 장소와 구간 거리를 보존합니다.
    List<CoursePlace> previousPlaces = List.copyOf(course.getPlaces());
    Map<Long, PlaceSnapshot> existingSnapshotsById = new HashMap<>();
    Map<String, String> existingLegDistances = new HashMap<>();
    for (int i = 0; i < previousPlaces.size(); i++) {
      CoursePlace existing = previousPlaces.get(i);
      if (existing.getId() != null) {
        existingSnapshotsById.put(existing.getId(), PlaceSnapshot.from(existing));
      }
      if (i < previousPlaces.size() - 1 && existing.getDistanceToNext() != null) {
        CoursePlace next = previousPlaces.get(i + 1);
        String legKey =
            legKey(
                existing.getLongitude(),
                existing.getLatitude(),
                next.getLongitude(),
                next.getLatitude());
        if (legKey != null) {
          existingLegDistances.putIfAbsent(legKey, existing.getDistanceToNext());
        }
      }
    }

    // 제목 업데이트
    course.updateTitle(request.title());

    // 기존 장소들 제거 후 새롭게 구성 (JPA orphanRemoval에 의해 삭제됨)
    course.getPlaces().clear();
    buildCoursePlaces(
        userId, course, request.savedPlaceIds(), existingSnapshotsById, existingLegDistances);

    return CourseResponse.from(course);
  }

  /** 코스를 삭제합니다. (하위 장소들도 연쇄 삭제됨) */
  @Transactional
  public void deleteCourse(Long userId, Long courseId) {
    Course course =
        courseRepository
            .findByIdAndUserId(courseId, userId)
            .orElseThrow(() -> new CustomException(ErrorCode.COURSE_NOT_FOUND));

    courseRepository.delete(course);
  }

  /** AI가 생성한 코스 미리보기를 실제 DB에 저장합니다. (isAiGenerated 플래그를 true로 설정) */
  @Transactional
  public CourseResponse saveAiCourse(Long userId, AiCourseSaveRequest request) {
    User user = getUser(userId);

    // 1. 코스 엔티티 생성 (AI 생성 명시)
    Course course = Course.builder().user(user).title(request.title()).isAiGenerated(true).build();

    List<AiCoursePlaceSaveDto> places = request.places();

    // 2. 전달받은 장소 리스트를 순회하며 CoursePlace 스냅샷 생성 및 거리 계산
    for (int i = 0; i < places.size(); i++) {
      AiCoursePlaceSaveDto placeDto = places.get(i);
      String distanceToNext = null;

      // 마지막 장소가 아니면 다음 장소까지의 휠체어 이동 거리를 계산
      if (i < places.size() - 1) {
        AiCoursePlaceSaveDto nextPlace = places.get(i + 1);
        distanceToNext =
            calculateDistanceByCoordinates(
                placeDto.longitude(), placeDto.latitude(),
                nextPlace.longitude(), nextPlace.latitude());
      }

      String sanitizedReason =
          RecommendationReasonGenerator.sanitize(placeDto.recommendationReason());
      if (i == 0 && RecommendationReasonGenerator.isProximityReason(sanitizedReason)) {
        sanitizedReason = null;
      }
      String recommendationReason =
          sanitizedReason != null
              ? sanitizedReason
              : RecommendationReasonGenerator.fallbackForCategory(placeDto.category());

      // 스냅샷 엔티티 생성
      CoursePlace coursePlace =
          CoursePlace.builder()
              .sequence(i)
              .originalPlaceId(placeDto.placeId())
              .name(placeDto.name())
              .category(placeDto.category())
              .address(placeDto.address())
              .latitude(placeDto.latitude())
              .longitude(placeDto.longitude())
              .photoUrl(placeDto.photoUrl())
              .distanceToNext(distanceToNext)
              .movingTip(recommendationReason)
              .build();

      course.addPlace(coursePlace);
    }

    Course savedCourse = courseRepository.save(course);
    return CourseResponse.from(savedCourse);
  }

  // --- Helper Methods ---

  private User getUser(Long userId) {
    return userRepository
        .findByIdAndIsDeletedFalse(userId)
        .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));
  }

  /** 장소 ID 목록을 순회하며 코스에 들어갈 장소(CoursePlace)를 빌드하고 거리를 계산합니다. */
  private void buildCoursePlaces(
      Long userId,
      Course course,
      List<Long> placeIds,
      Map<Long, PlaceSnapshot> existingSnapshotsById,
      Map<String, String> existingLegDistances) {
    if (placeIds == null || placeIds.isEmpty()) {
      throw new CustomException(ErrorCode.COURSE_PLACE_EMPTY);
    }

    Map<Long, PlaceSnapshot> resolvedCache = new HashMap<>();
    List<PlaceSnapshot> resolvedPlaces = new ArrayList<>(placeIds.size());
    for (Long placeId : placeIds) {
      PlaceSnapshot snapshot =
          resolvedCache.computeIfAbsent(
              placeId,
              id ->
                  savedPlaceRepository
                      .findByIdAndPlaceListUserId(id, userId)
                      .map(PlaceSnapshot::from)
                      .orElseGet(
                          () -> {
                            PlaceSnapshot existing = existingSnapshotsById.get(id);
                            if (existing != null) {
                              return existing;
                            }
                            throw new CustomException(ErrorCode.SAVED_PLACE_NOT_FOUND);
                          }));
      resolvedPlaces.add(snapshot);
    }

    for (int i = 0; i < resolvedPlaces.size(); i++) {
      PlaceSnapshot current = resolvedPlaces.get(i);
      String distanceToNext = null;

      // 마지막 장소가 아니면 다음 장소까지의 휠체어 이동 거리를 계산 (동일 구간은 재계산 생략)
      if (i < resolvedPlaces.size() - 1) {
        PlaceSnapshot next = resolvedPlaces.get(i + 1);
        String legKey =
            legKey(current.longitude(), current.latitude(), next.longitude(), next.latitude());
        distanceToNext =
            legKey != null && existingLegDistances.containsKey(legKey)
                ? existingLegDistances.get(legKey)
                : calculateDistanceByCoordinates(
                    current.longitude(), current.latitude(), next.longitude(), next.latitude());
      }

      String preservedReason = RecommendationReasonGenerator.sanitize(current.movingTip());
      if (RecommendationReasonGenerator.isProximityReason(preservedReason)) {
        boolean samePreviousStop = false;
        if (i > 0) {
          PlaceSnapshot prev = resolvedPlaces.get(i - 1);
          String incomingLegKey =
              legKey(prev.longitude(), prev.latitude(), current.longitude(), current.latitude());
          samePreviousStop =
              incomingLegKey != null && existingLegDistances.containsKey(incomingLegKey);
        }
        if (!samePreviousStop) {
          preservedReason = null;
        }
      }
      CoursePlace coursePlace =
          CoursePlace.builder()
              .sequence(i)
              .originalPlaceId(current.originalPlaceId())
              .name(current.name())
              .category(current.category())
              .address(current.address())
              .latitude(current.latitude())
              .longitude(current.longitude())
              .photoUrl(current.photoUrl())
              .distanceToNext(distanceToNext)
              .movingTip(
                  preservedReason != null
                      ? RecommendationReasonGenerator.normalizeLegacyCaution(
                          preservedReason, current.category())
                      : RecommendationReasonGenerator.fallbackForCategory(current.category()))
              .build();

      course.addPlace(coursePlace);
    }
  }

  private String legKey(Double startLng, Double startLat, Double endLng, Double endLat) {
    if (startLng == null || startLat == null || endLng == null || endLat == null) {
      return null;
    }
    return startLng + "," + startLat + "->" + endLng + "," + endLat;
  }

  private record PlaceSnapshot(
      String originalPlaceId,
      String name,
      PlaceCategory category,
      String address,
      Double latitude,
      Double longitude,
      String photoUrl,
      String movingTip) {
    private static PlaceSnapshot from(SavedPlace savedPlace) {
      return new PlaceSnapshot(
          savedPlace.getPlaceId(),
          savedPlace.getName(),
          savedPlace.getCategory(),
          savedPlace.getAddress(),
          savedPlace.getLatitude(),
          savedPlace.getLongitude(),
          savedPlace.getPhotoUrl(),
          null);
    }

    private static PlaceSnapshot from(CoursePlace coursePlace) {
      return new PlaceSnapshot(
          coursePlace.getOriginalPlaceId(),
          coursePlace.getName(),
          coursePlace.getCategory(),
          coursePlace.getAddress(),
          coursePlace.getLatitude(),
          coursePlace.getLongitude(),
          coursePlace.getPhotoUrl(),
          coursePlace.getMovingTip());
    }
  }

  /** 좌표를 기반으로 두 장소 간의 휠체어 길찾기 결과를 요청합니다. */
  private String calculateDistanceByCoordinates(
      Double currentLng, Double currentLat, Double nextLng, Double nextLat) {
    try {
      WheelchairRouteResponse routeResponse =
          orsRouteService.getWheelchairRoute(currentLng, currentLat, nextLng, nextLat);

      double meters = routeResponse.totalDistanceMeter();
      return formatDistance(meters);

    } catch (CustomException e) {
      log.warn("경로를 찾을 수 없거나 에러가 발생했습니다.");
      return "경로 없음"; // 프론트엔드에서 예외 처리할 수 있도록 텍스트 반환
    } catch (Exception e) {
      log.error("경로 탐색 중 예상치 못한 에러 발생", e);
      return "거리 계산 실패";
    }
  }

  /** 거리를 UI 친화적인 포맷(예: "1.3km", "500m")으로 변환합니다. */
  private String formatDistance(double meters) {
    if (meters < 1000) {
      return String.format("%.0fm", meters); // 예: 500m
    } else {
      return String.format("%.1fkm", meters / 1000.0); // 예: 1.3km
    }
  }
}
