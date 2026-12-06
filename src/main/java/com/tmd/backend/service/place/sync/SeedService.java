package com.tmd.backend.service.place.sync;

import com.tmd.backend.common.PetInfoStatus;
import com.tmd.backend.domain.place.Place;
import com.tmd.backend.domain.place.PlacePetInfo;
import com.tmd.backend.external.tourapi.TourApiClient;
import com.tmd.backend.external.tourapi.TourApiPetInfoItem;
import com.tmd.backend.repository.place.PlacePetInfoRepository;
import com.tmd.backend.repository.place.PlaceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class SeedService {
    private final TourApiClient tourApiClient;
    private final PlaceRepository placeRepository;
    private final PlacePetInfoRepository placePetInfoRepository;

    private static final int DAILY_API_LIMIT = 500;
    private static final int BATCH_SIZE = 50;

    @Async
    public void seedAllPlaces() {
        log.info("Place 시딩 시작");
        List<Place> allPlaces = tourApiClient.getTourSyncList().stream()
            .map(Place::from)
            .toList();
        log.info("전국 Place 개수: {}", allPlaces.size());
        placeRepository.saveAll(allPlaces);
        log.info("Place 시딩 완료");
    }

    public void fetchPetPolicies() {
        log.info("PlacePetInfo 수집 시작");

        int totalApiCallCount = 0;
        int totalSavedCount = 0;
        boolean limitExceeded = false;

        while (totalApiCallCount < DAILY_API_LIMIT) {

            int remaining = DAILY_API_LIMIT - totalApiCallCount;
            int batchSize = Math.min(BATCH_SIZE, remaining);

            List<Place> targets =
                placeRepository.findPlacesWithoutPetInfo(batchSize);

            if (targets.isEmpty()) {
                log.info("모든 Place의 PetInfo 수집 완료");
                break;
            }

            List<PlacePetInfo> petInfoList = new ArrayList<>();

            for (Place place : targets) {

                if (totalApiCallCount >= DAILY_API_LIMIT) {
                    break;
                }

                totalApiCallCount++;

                try {
                    TourApiPetInfoItem item =
                        tourApiClient.getPetTourInfo(place.getContentId());

                    if (item != null) {
                        petInfoList.add(
                            PlacePetInfo.from(place, item, PetInfoStatus.SUCCESS)
                        );
                    }
                    else{
                        petInfoList.add(
                            PlacePetInfo.empty(place, PetInfoStatus.NO_DATA)
                        );
                    }

                } catch (HttpClientErrorException.TooManyRequests e) {
                    limitExceeded = true;

                    log.warn(
                        "일일 API 호출 한도 초과 - 현재까지 API 호출: {}회",
                        totalApiCallCount
                    );

                    break;
                }
            }

            // 429가 발생했더라도 지금까지 성공한 데이터는 저장
            if (!petInfoList.isEmpty()) {
                placePetInfoRepository.saveAll(petInfoList);
                totalSavedCount += petInfoList.size();
            }

            log.info(
                "배치 완료 - 대상: {}건 / API 호출: {}회 / 저장: {}건 / 누적 호출: {}회 / 누적 저장: {}건",
                targets.size(),
                targets.size(),
                petInfoList.size(),
                totalApiCallCount,
                totalSavedCount
            );

            if (limitExceeded) {
                log.warn("일일 API 호출 한도 초과로 수집을 종료합니다.");
                break;
            }
        }
        log.info(
            "PlacePetInfo 수집 종료 - 총 API 호출: {}회 / 총 저장: {}건",
            totalApiCallCount,
            totalSavedCount
        );
    }

}
