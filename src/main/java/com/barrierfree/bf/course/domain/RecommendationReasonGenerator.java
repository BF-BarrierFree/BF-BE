package com.barrierfree.bf.course.domain;

import com.barrierfree.bf.course.dto.AiCourseGenerateRequest;
import com.barrierfree.bf.global.enums.MobilityType;
import com.barrierfree.bf.place.domain.PlaceCategory;
import com.barrierfree.bf.place.dto.PlaceSearchResponse;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * AI 추천 코스의 장소별 추천 이유를 생성하는 도메인 헬퍼.
 *
 * <p>확인된(Boolean.TRUE) 무장애 시설 정보만 사실 기반으로 안내하며, 확인된 시설 데이터가 없을 때는 미확인 시설을 추측하거나 주의사항 문구를 출력하지 않고
 * 동선·테마·동행자 기반의 긍정적 추천 이유를 생성합니다.
 */
public final class RecommendationReasonGenerator {

  private static final int MAX_FACILITIES_IN_REASON = 2;
  private static final double NEARBY_DISTANCE_METERS = 1500.0;

  private static final Set<String> LEGACY_CAUTION_TIPS =
      Set.of(
          "접근로 단차에 유의하며 이동하세요.",
          "출입구 턱이나 휠체어 진입 가능 여부를 매장에 미리 확인하시면 좋습니다.",
          "관광지 내 휠체어용 완만한 경사로나 전용 산책로를 이용해 보세요.",
          "포장된 산책로를 이용하시고, 경사 구간에서는 주의해 주세요.",
          "장애인 전용 객실이나 엘리베이터 접근성을 데스크에 문의하세요.",
          "엘리베이터 위치나 교통약자 승하차 지원 서비스를 미리 확인하세요.",
          "엘리베이터가 잘 갖춰져 있으며, 1층 중심 동선을 추천합니다.",
          "완만한 경사로를 이용하고, 필요한 경우 내부 안내 데스크에 문의하세요.");

  private static final Set<String> PROXIMITY_REASONS =
      Set.of(
          "이전 장소와 가까워 편하게 이어지는 식사 코스",
          "이전 장소와 가까워 여유롭게 쉬어가기 좋은 카페",
          "하루 일정을 마치고 편하게 이동하기 좋은 숙소",
          "이전 장소와 가까워 이동 부담이 적은 휴식 코스",
          "이전 장소와 가까워 동선이 자연스러운 관람 코스",
          "이전 장소와 가까워 이동 부담이 적은 추천 코스");

  public record GeneratedReason(String reason, boolean accessibilityMatched) {}

  private RecommendationReasonGenerator() {}

  public static GeneratedReason generateWithMeta(
      PlaceSearchResponse.PlaceSummary place,
      AiCourseGenerateRequest request,
      int sequence,
      Double distanceFromPreviousMeters) {
    if (place == null) {
      return new GeneratedReason(fallbackForCategory(null), false);
    }

    List<MobilityType> requestedMobilityTypes =
        request == null || request.mobilityTypes() == null
            ? List.of()
            : request.mobilityTypes().stream().filter(Objects::nonNull).toList();

    boolean hasSpecificMobilityTypes =
        requestedMobilityTypes.stream().anyMatch(type -> type != MobilityType.OTHER);

    List<String> confirmedFacilities =
        hasSpecificMobilityTypes
            ? collectBestMatchingFacilities(place, requestedMobilityTypes)
            : collectGeneralConfirmedFacilities(place);

    if (!confirmedFacilities.isEmpty()) {
      List<String> topFacilities =
          confirmedFacilities.subList(
              0, Math.min(MAX_FACILITIES_IN_REASON, confirmedFacilities.size()));
      return new GeneratedReason(String.join("·", topFacilities) + " 이용 가능", true);
    }

    if (sequence > 0
        && distanceFromPreviousMeters != null
        && Double.isFinite(distanceFromPreviousMeters)
        && distanceFromPreviousMeters <= NEARBY_DISTANCE_METERS) {
      return new GeneratedReason(proximityReason(place.category()), false);
    }

    CourseCompanion companion = request == null ? null : request.companion();
    CourseTheme theme = request == null ? null : request.theme();
    return new GeneratedReason(contextReason(place.category(), companion, theme), false);
  }

  public static String generate(
      PlaceSearchResponse.PlaceSummary place,
      AiCourseGenerateRequest request,
      int sequence,
      Double distanceFromPreviousMeters) {
    return generateWithMeta(place, request, sequence, distanceFromPreviousMeters).reason();
  }

  public static boolean isProximityReason(String reason) {
    return reason != null && PROXIMITY_REASONS.contains(reason.trim());
  }

  public static String fallbackForCategory(PlaceCategory category) {
    if (category == null) {
      return "일정 동선에 맞춰 방문하기 좋은 추천 장소";
    }
    return switch (category) {
      case FOOD -> "일정 중 편하게 들르기 좋은 식사 코스";
      case CAFE -> "이동 중 여유롭게 쉬어가기 좋은 카페";
      case TOUR_CULTURE -> "테마에 맞춰 둘러보기 좋은 문화·관광 명소";
      case PARK_TRAIL -> "도심 속에서 여유롭게 즐기기 좋은 휴식 공간";
      case LODGING -> "일정 동선에 맞춰 머물기 좋은 거점 숙소";
      case TRANSPORTATION -> "코스 이동을 편리하게 이어주는 교통 거점";
      case PUBLIC_FACILITY -> "일정 중 편하게 이용하기 좋은 공공·편의 공간";
      case ETC -> "일정 동선에 맞춰 방문하기 좋은 추천 장소";
    };
  }

  public static String sanitize(String rawReason) {
    if (rawReason == null) {
      return null;
    }
    String cleaned =
        rawReason.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").replaceAll("\\s+", " ").trim();
    return cleaned.isEmpty() ? null : cleaned;
  }

  public static String normalizeLegacyCaution(String storedTip, PlaceCategory category) {
    if (storedTip == null || storedTip.isBlank()) {
      return storedTip;
    }
    if (LEGACY_CAUTION_TIPS.contains(storedTip.trim())) {
      return fallbackForCategory(category);
    }
    return storedTip;
  }

  private static List<String> collectBestMatchingFacilities(
      PlaceSearchResponse.PlaceSummary place, List<MobilityType> mobilityTypes) {
    List<String> best = List.of();
    for (MobilityType mobilityType : mobilityTypes) {
      List<String> matched = collectFacilitiesForType(place, mobilityType);
      if (matched.size() > best.size()) {
        best = matched;
      }
    }
    return best;
  }

  private static List<String> collectFacilitiesForType(
      PlaceSearchResponse.PlaceSummary place, MobilityType mobilityType) {
    Set<String> facilities = new LinkedHashSet<>();
    switch (mobilityType) {
      case WHEELCHAIR -> {
        addIfTrue(facilities, place.wheelchairAccessibleEntrance(), "휠체어 출입구");
        addIfTrue(facilities, place.ramp(), "경사로");
        addIfTrue(facilities, place.elevator(), "엘리베이터");
        addIfTrue(facilities, place.wheelchairAccessibleRestroom(), "장애인 화장실");
        addIfTrue(facilities, place.wheelchairAccessibleParking(), "장애인 주차장");
        addIfTrue(facilities, place.wheelchairAccessibleSeating(), "휠체어 좌석");
      }
      case STROLLER -> {
        addIfTrue(facilities, place.strollerRental(), "유모차 대여");
        addIfTrue(facilities, place.nursingRoom(), "수유실");
        addIfTrue(facilities, place.wheelchairAccessibleEntrance(), "무장애 출입구");
        addIfTrue(facilities, place.elevator(), "엘리베이터");
      }
      case VISUAL_IMPAIRMENT -> {
        addIfTrue(facilities, place.voiceGuidance(), "음성 안내");
        addIfTrue(facilities, place.brailleBlock(), "점자블록");
      }
      case HEARING_IMPAIRMENT -> {
        addIfTrue(facilities, place.signLanguage(), "수어 안내");
        addIfTrue(facilities, place.subtitleService(), "자막 안내");
        addIfTrue(facilities, place.hearingSupport(), "청각 보조시설");
      }
      case COGNITIVE_DEVELOPMENTAL -> {
        addIfTrue(facilities, place.restArea(), "휴게 공간");
        addIfTrue(facilities, place.nursingRoom(), "수유실");
        addIfTrue(facilities, place.wheelchairAccessibleEntrance(), "무장애 출입구");
        addIfTrue(facilities, place.wheelchairAccessibleRestroom(), "장애인 화장실");
        addIfTrue(facilities, place.elevator(), "엘리베이터");
      }
      case OTHER -> {
        // OTHER 유형은 상위 분기에서 일반 확인 시설 또는 동선/테마 기반 추천 이유를 사용합니다.
      }
    }
    return new ArrayList<>(facilities);
  }

  private static List<String> collectGeneralConfirmedFacilities(
      PlaceSearchResponse.PlaceSummary place) {
    Set<String> facilities = new LinkedHashSet<>();
    addIfTrue(facilities, place.wheelchairAccessibleEntrance(), "무장애 출입구");
    addIfTrue(facilities, place.elevator(), "엘리베이터");
    addIfTrue(facilities, place.ramp(), "경사로");
    addIfTrue(facilities, place.restArea(), "휴게 공간");
    addIfTrue(facilities, place.wheelchairAccessibleRestroom(), "장애인 화장실");
    addIfTrue(facilities, place.wheelchairAccessibleParking(), "장애인 주차장");
    return new ArrayList<>(facilities);
  }

  private static void addIfTrue(Set<String> target, Boolean flag, String label) {
    if (Boolean.TRUE.equals(flag)) {
      target.add(label);
    }
  }

  private static String proximityReason(PlaceCategory category) {
    if (category == null) {
      return "이전 장소와 가까워 이동 부담이 적은 추천 코스";
    }
    return switch (category) {
      case FOOD -> "이전 장소와 가까워 편하게 이어지는 식사 코스";
      case CAFE -> "이전 장소와 가까워 여유롭게 쉬어가기 좋은 카페";
      case LODGING -> "하루 일정을 마치고 편하게 이동하기 좋은 숙소";
      case PARK_TRAIL -> "이전 장소와 가까워 이동 부담이 적은 휴식 코스";
      case TOUR_CULTURE -> "이전 장소와 가까워 동선이 자연스러운 관람 코스";
      case TRANSPORTATION, PUBLIC_FACILITY, ETC -> "이전 장소와 가까워 이동 부담이 적은 추천 코스";
    };
  }

  private static String contextReason(
      PlaceCategory category, CourseCompanion companion, CourseTheme theme) {
    String companionPhrase = companionPhrase(companion);
    if (category == null) {
      return companionPhrase + " 방문하기 좋은 추천 코스";
    }
    return switch (category) {
      case FOOD -> companionPhrase + " 즐기기 좋은 지역 식사 코스";
      case CAFE -> companionPhrase + " 쉬어가기 좋은 휴식 카페";
      case LODGING -> companionPhrase + " 머물기 좋은 일정 거점 숙소";
      case PARK_TRAIL -> companionPhrase + " 둘러보기 좋은 자연·휴식 명소";
      case TOUR_CULTURE ->
          theme == CourseTheme.CULTURE_ART
              ? companionPhrase + " 즐기기 좋은 문화·예술 명소"
              : companionPhrase + " 둘러보기 좋은 대표 관광 명소";
      case ETC ->
          theme == CourseTheme.SHOPPING
              ? companionPhrase + " 둘러보기 좋은 쇼핑 스팟"
              : companionPhrase + " 방문하기 좋은 추천 코스";
      case TRANSPORTATION -> "코스 이동을 편리하게 이어주는 교통 거점";
      case PUBLIC_FACILITY -> companionPhrase + " 편하게 이용하기 좋은 공공·편의 공간";
    };
  }

  private static String companionPhrase(CourseCompanion companion) {
    if (companion == null) {
      return "여유롭게";
    }
    return switch (companion) {
      case ALONE -> "혼자 여유롭게";
      case FRIENDS -> "친구와 함께";
      case COUPLE -> "연인과 함께";
      case FAMILY -> "가족과 함께";
    };
  }
}
