package com.barrierfree.bf.place.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.barrierfree.bf.global.enums.MobilityType;
import com.barrierfree.bf.global.exception.CustomException;
import com.barrierfree.bf.global.exception.ErrorCode;
import com.barrierfree.bf.place.domain.PlaceCategory;
import com.barrierfree.bf.place.dto.GooglePlaceResponseDto;
import com.barrierfree.bf.place.dto.PlaceDetailResponse;
import com.barrierfree.bf.place.dto.PlaceSearchResponse;
import com.barrierfree.bf.place.dto.PublicBarrierFreeInfo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class PlaceServiceTest {

  private final PlaceSearchHistoryService placeSearchHistoryService =
      Mockito.mock(PlaceSearchHistoryService.class);
  private final TourBarrierFreeService tourBarrierFreeService =
      Mockito.mock(TourBarrierFreeService.class);
  private final List<ClientRequest> capturedRequests = new ArrayList<>();
  private ExchangeFunction exchangeFunction;
  private PlaceService service;

  @BeforeEach
  void setUp() {
    capturedRequests.clear();
    exchangeFunction =
        request -> {
          capturedRequests.add(request);
          return Mono.just(ClientResponse.create(HttpStatus.OK).build());
        };
    service = newPlaceService(exchangeFunction);
  }

  private PlaceService newPlaceService(ExchangeFunction fn) {
    WebClient webClient = WebClient.builder().exchangeFunction(fn).build();
    PlaceService placeService =
        new PlaceService(webClient, placeSearchHistoryService, tourBarrierFreeService);
    ReflectionTestUtils.setField(placeService, "googleApiKey", "test-api-key");
    return placeService;
  }

  @Test
  void usesActualCafeCategoryForRestaurantSearchResult() {
    GooglePlaceResponseDto.Place place = new GooglePlaceResponseDto.Place();
    ReflectionTestUtils.setField(place, "types", List.of("cafe", "food", "establishment"));
    PlaceSearchResponse.PlaceSummary summary =
        ReflectionTestUtils.invokeMethod(
            service, "toPlaceSummary", place, PlaceCategory.FOOD, false, new HashMap<>());
    assertThat(summary.category()).isEqualTo(PlaceCategory.CAFE);
    assertThat(summary.categoryLabel()).isEqualTo(PlaceCategory.CAFE.getLabel());
  }

  @Test
  void usesActualRestaurantCategoryForCafeSearchResult() {
    GooglePlaceResponseDto.Place place = new GooglePlaceResponseDto.Place();
    ReflectionTestUtils.setField(place, "types", List.of("restaurant", "food"));
    PlaceSearchResponse.PlaceSummary summary =
        ReflectionTestUtils.invokeMethod(
            service, "toPlaceSummary", place, PlaceCategory.CAFE, false, new HashMap<>());
    assertThat(summary.category()).isEqualTo(PlaceCategory.FOOD);
  }

  @Test
  void keepsRequestedFoodOrCafeCategoryWhenTypesCannotBeRecognized() {
    GooglePlaceResponseDto.Place place = new GooglePlaceResponseDto.Place();
    ReflectionTestUtils.setField(place, "types", List.of("establishment", "point_of_interest"));

    for (PlaceCategory requestedCategory : List.of(PlaceCategory.FOOD, PlaceCategory.CAFE)) {
      PlaceSearchResponse.PlaceSummary summary =
          ReflectionTestUtils.invokeMethod(
              service, "toPlaceSummary", place, requestedCategory, false, new HashMap<>());

      assertThat(summary.category()).isEqualTo(requestedCategory);
    }
  }

  @Test
  void rejectsCategorySearchWithoutValidMapArea() {
    assertThatThrownBy(
            () -> service.searchByCategory("CAFE", null, 127.0, 1000, 20, List.of(), List.of()))
        .isInstanceOfSatisfying(
            CustomException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE));
  }

  @Test
  void rejectsEtcCategorySearch() {
    assertThatThrownBy(
            () -> service.searchByCategory("ETC", 37.5, 127.0, 1000, 20, List.of(), List.of()))
        .isInstanceOfSatisfying(
            CustomException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE));
  }

  @Test
  void placeDetailUsesMinimalEnterpriseFieldMaskWithoutAtmosphereFields() {
    String detailJson =
        """
        {
          "id": "place-1",
          "displayName": {"text": "롯데월드"},
          "formattedAddress": "서울 송파구",
          "location": {"latitude": 37.511, "longitude": 127.098},
          "types": ["tourist_attraction"],
          "nationalPhoneNumber": "02-1661-2000",
          "regularOpeningHours": {
            "openNow": true,
            "weekdayDescriptions": ["월요일: 오전 10:00~오후 9:00", "화요일: 오전 10:00~오후 9:00"]
          },
          "photos": [{"name": "places/place-1/photos/photo-1"}]
        }
        """;
    PlaceService detailService =
        newPlaceService(
            request -> {
              capturedRequests.add(request);
              return Mono.just(
                  ClientResponse.create(HttpStatus.OK)
                      .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                      .body(detailJson)
                      .build());
            });

    when(tourBarrierFreeService.findByPlaceNameAndLocation(eq("롯데월드"), any(), any()))
        .thenReturn(PublicBarrierFreeInfo.notFound());

    PlaceDetailResponse response = detailService.getDetail("place-1", "session-123");

    assertThat(response.openNow()).isTrue();
    assertThat(response.weekdayDescriptions())
        .containsExactly("월요일: 오전 10:00~오후 9:00", "화요일: 오전 10:00~오후 9:00");
    assertThat(response.phoneNumber()).isEqualTo("02-1661-2000");
    assertThat(response.websiteUri()).isNull();
    assertThat(response.reviewCount()).isNull();
    assertThat(response.photoUrl()).contains("photo-1");

    assertThat(capturedRequests).hasSize(1);
    ClientRequest sent = capturedRequests.getFirst();
    assertThat(sent.url().toString()).contains("sessionToken=session-123");
    String fieldMask = sent.headers().getFirst("X-Goog-FieldMask");
    assertThat(fieldMask).isNotBlank();
    assertThat(fieldMask)
        .doesNotContain("reviews")
        .doesNotContain("editorialSummary")
        .doesNotContain("generativeSummary")
        .doesNotContain("allowsDogs")
        .doesNotContain("parkingOptions")
        .doesNotContain("websiteUri")
        .doesNotContain("userRatingCount");
  }

  @Test
  void courseCandidateSearchUsesProFieldMaskWithoutPhotosAndSkipsTourApiForCafe() {
    String nearbyJson =
        """
        {
          "places": [
            {
              "id": "cafe-1",
              "displayName": {"text": "브런치 카페 1"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5665, "longitude": 126.9780},
              "types": ["cafe", "restaurant", "food"],
              "accessibilityOptions": {"wheelchairAccessibleEntrance": true}
            },
            {
              "id": "cafe-2",
              "displayName": {"text": "브런치 카페 2"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5666, "longitude": 126.9781},
              "types": ["cafe"]
            },
            {
              "id": "cafe-3",
              "displayName": {"text": "브런치 카페 3"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5667, "longitude": 126.9782},
              "types": ["cafe"]
            },
            {
              "id": "cafe-4",
              "displayName": {"text": "브런치 카페 4"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5668, "longitude": 126.9783},
              "types": ["cafe"]
            },
            {
              "id": "cafe-5",
              "displayName": {"text": "브런치 카페 5"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5669, "longitude": 126.9784},
              "types": ["cafe"]
            },
            {
              "id": "cafe-6",
              "displayName": {"text": "브런치 카페 6"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5670, "longitude": 126.9785},
              "types": ["cafe"]
            }
          ]
        }
        """;
    PlaceService nearbyService =
        newPlaceService(
            request -> {
              capturedRequests.add(request);
              return Mono.just(
                  ClientResponse.create(HttpStatus.OK)
                      .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                      .body(nearbyJson)
                      .build());
            });

    PlaceSearchResponse response =
        nearbyService.searchCourseCandidates(
            PlaceCategory.CAFE, 37.5665, 126.9780, 10000, List.of(MobilityType.WHEELCHAIR));

    assertThat(response.places()).hasSize(6);
    PlaceSearchResponse.PlaceSummary candidate = response.places().getFirst();
    assertThat(candidate.category()).isEqualTo(PlaceCategory.CAFE);
    assertThat(candidate.photoUrl()).isNull();
    assertThat(candidate.photoUrls()).isEmpty();
    assertThat(candidate.wheelchairAccessibleEntrance()).isTrue();

    assertThat(capturedRequests).hasSize(1);
    String fieldMask = capturedRequests.getFirst().headers().getFirst("X-Goog-FieldMask");
    assertThat(fieldMask)
        .doesNotContain("photos")
        .doesNotContain("regularOpeningHours")
        .doesNotContain("nationalPhoneNumber")
        .doesNotContain("userRatingCount");
    verify(tourBarrierFreeService, never()).findByPlaceNameAndLocation(any(), any(), any());
  }

  @Test
  void courseCandidateSearchSupportsShoppingTypeOverrideAndSkipsTourApiWhenGoogleMatches() {
    String nearbyJson =
        """
        {
          "places": [
            {
              "id": "mall-1",
              "displayName": {"text": "명동 쇼핑몰"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5665, "longitude": 126.9780},
              "types": ["shopping_mall"],
              "accessibilityOptions": {"wheelchairAccessibleEntrance": true}
            }
          ]
        }
        """;
    PlaceService nearbyService =
        newPlaceService(
            request -> {
              capturedRequests.add(request);
              return Mono.just(
                  ClientResponse.create(HttpStatus.OK)
                      .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                      .body(nearbyJson)
                      .build());
            });

    PlaceSearchResponse response =
        nearbyService.searchCourseCandidates(
            PlaceCategory.ETC,
            List.of("shopping_mall", "department_store", "market"),
            "쇼핑",
            37.5665,
            126.9780,
            10000,
            List.of(MobilityType.WHEELCHAIR));

    assertThat(response.places()).hasSize(1);
    assertThat(response.places().getFirst().category()).isEqualTo(PlaceCategory.ETC);
    assertThat(response.places().getFirst().categoryLabel()).isEqualTo("쇼핑");
    assertThat(response.places().getFirst().photoUrl()).isNull();
    verify(tourBarrierFreeService, never()).findByPlaceNameAndLocation(any(), any(), any());
  }

  @Test
  void courseCandidateSearchQueriesTourApiOnlyForUnmatchedTourCategories() {
    String nearbyJson =
        """
        {
          "places": [
            {
              "id": "tour-1",
              "displayName": {"text": "경복궁"},
              "formattedAddress": "서울 종로구",
              "location": {"latitude": 37.5665, "longitude": 126.9780},
              "types": ["tourist_attraction"],
              "accessibilityOptions": {"wheelchairAccessibleEntrance": true}
            },
            {
              "id": "tour-2",
              "displayName": {"text": "덕수궁"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5658, "longitude": 126.9751},
              "types": ["tourist_attraction"]
            }
          ]
        }
        """;
    PlaceService nearbyService =
        newPlaceService(
            request -> {
              capturedRequests.add(request);
              return Mono.just(
                  ClientResponse.create(HttpStatus.OK)
                      .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                      .body(nearbyJson)
                      .build());
            });
    when(tourBarrierFreeService.findByPlaceNameAndLocation(eq("덕수궁"), any(), any()))
        .thenReturn(PublicBarrierFreeInfo.notFound());

    nearbyService.searchCourseCandidates(
        PlaceCategory.TOUR_CULTURE, 37.5665, 126.9780, 10000, List.of(MobilityType.WHEELCHAIR));

    verify(tourBarrierFreeService, never()).findByPlaceNameAndLocation(eq("경복궁"), any(), any());
    verify(tourBarrierFreeService, times(1)).findByPlaceNameAndLocation(eq("덕수궁"), any(), any());
  }

  @Test
  void getPhotoIncludesPublicCacheControlHeader() {
    PlaceService photoService =
        newPlaceService(
            request -> {
              capturedRequests.add(request);
              if (request.url().toString().contains("skipHttpRedirect=true")) {
                return Mono.just(
                    ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body("{\"photoUri\":\"https://lh3.googleusercontent.com/test-photo\"}")
                        .build());
              }
              return Mono.just(
                  ClientResponse.create(HttpStatus.OK)
                      .header(HttpHeaders.CONTENT_TYPE, MediaType.IMAGE_JPEG_VALUE)
                      .body("fake-image-bytes")
                      .build());
            });

    ResponseEntity<byte[]> response = photoService.getPhoto("places/place-1/photos/photo-1", 800);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getHeaders().getCacheControl())
        .contains("max-age=86400")
        .contains("public");
    assertThat(response.getBody()).isNotEmpty();
  }

  @Test
  void includesOpeningHoursAndReviewCountInPlaceSearchSummary() {
    GooglePlaceResponseDto.Place place = new GooglePlaceResponseDto.Place();
    GooglePlaceResponseDto.LocalizedText displayName = new GooglePlaceResponseDto.LocalizedText();
    GooglePlaceResponseDto.Location location = new GooglePlaceResponseDto.Location();
    GooglePlaceResponseDto.OpeningHours openingHours = new GooglePlaceResponseDto.OpeningHours();

    ReflectionTestUtils.setField(displayName, "text", "Star Cafe");
    ReflectionTestUtils.setField(location, "latitude", 37.5);
    ReflectionTestUtils.setField(location, "longitude", 127.0);
    ReflectionTestUtils.setField(openingHours, "openNow", false);
    ReflectionTestUtils.setField(
        openingHours,
        "weekdayDescriptions",
        List.of("Monday: 10:00 AM-9:00 PM", "Tuesday: 10:00 AM-9:00 PM"));
    ReflectionTestUtils.setField(place, "id", "place-1");
    ReflectionTestUtils.setField(place, "displayName", displayName);
    ReflectionTestUtils.setField(place, "formattedAddress", "Seoul");
    ReflectionTestUtils.setField(place, "location", location);
    ReflectionTestUtils.setField(place, "regularOpeningHours", openingHours);
    ReflectionTestUtils.setField(place, "nationalPhoneNumber", "02-123-4567");
    ReflectionTestUtils.setField(place, "userRatingCount", 123);
    ReflectionTestUtils.setField(
        place,
        "photos",
        List.of(
            photo("places/place-1/photos/photo-1"),
            photo("places/place-1/photos/photo-2"),
            photo("places/place-1/photos/photo-3"),
            photo("places/place-1/photos/photo-4"),
            photo("places/place-1/photos/photo-5"),
            photo("places/place-1/photos/photo-6"),
            photo("places/place-1/photos/photo-7"),
            photo("places/place-1/photos/photo-8")));

    PlaceSearchResponse.PlaceSummary summary =
        ReflectionTestUtils.invokeMethod(
            service, "toPlaceSummary", place, PlaceCategory.CAFE, false, new HashMap<>());

    assertThat(summary.openNow()).isFalse();
    assertThat(summary.phoneNumber()).isEqualTo("02-123-4567");
    assertThat(summary.weekdayDescriptions())
        .containsExactly("Monday: 10:00 AM-9:00 PM", "Tuesday: 10:00 AM-9:00 PM");
    assertThat(summary.reviewCount()).isEqualTo(123);
    assertThat(summary.photoUrl()).contains("photo-1");
    assertThat(summary.photoUrls()).hasSize(7);
    assertThat(summary.photoUrls().getFirst()).isEqualTo(summary.photoUrl());
    assertThat(summary.photoUrls().getLast()).contains("photo-7");
    verify(tourBarrierFreeService, never()).findByPlaceNameAndLocation(any(), any(), any());
  }

  @Test
  void courseCandidateSearchFallsBackToIncludedTypesAndPreservesRequestedFoodCategory() {
    String sparsePrimaryJson =
        """
        {
          "places": [
            {
              "id": "food-1",
              "displayName": {"text": "브런치 레스토랑"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5665, "longitude": 126.9780},
              "types": ["korean_restaurant", "cafe", "food"]
            }
          ]
        }
        """;
    String broaderFallbackJson =
        """
        {
          "places": [
            {
              "id": "food-1",
              "displayName": {"text": "브런치 레스토랑"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5665, "longitude": 126.9780},
              "types": ["korean_restaurant", "cafe", "food"]
            },
            {
              "id": "food-2",
              "displayName": {"text": "한식당"},
              "formattedAddress": "서울 중구",
              "location": {"latitude": 37.5670, "longitude": 126.9785},
              "types": ["korean_restaurant", "food"]
            }
          ]
        }
        """;
    PlaceService fallbackService =
        newPlaceService(
            request -> {
              capturedRequests.add(request);
              String json = capturedRequests.size() == 1 ? sparsePrimaryJson : broaderFallbackJson;
              return Mono.just(
                  ClientResponse.create(HttpStatus.OK)
                      .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                      .body(json)
                      .build());
            });

    PlaceSearchResponse response =
        fallbackService.searchCourseCandidates(
            PlaceCategory.FOOD, 37.5665, 126.9780, 10000, List.of(MobilityType.HEARING_IMPAIRMENT));

    assertThat(capturedRequests).hasSize(2);
    assertThat(response.places()).hasSize(2);
    assertThat(response.places())
        .allSatisfy(place -> assertThat(place.category()).isEqualTo(PlaceCategory.FOOD));
  }

  private GooglePlaceResponseDto.Photo photo(String name) {
    GooglePlaceResponseDto.Photo photo = new GooglePlaceResponseDto.Photo();
    ReflectionTestUtils.setField(photo, "name", name);
    return photo;
  }
}
