package com.tmd.backend.repository.place;

import com.tmd.backend.domain.place.PlacePetInfo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface PlacePetInfoRepository extends JpaRepository<PlacePetInfo, Long> {
    Optional<PlacePetInfo> findByPlaceId(Long placeId);

    @Query("SELECT p.place.id FROM PlacePetInfo p")
    List<Long> findAllProcessedPlaceIds();

}

