package com.tmd.backend.repository.place;

import com.tmd.backend.config.QuerydslConfig;
import com.tmd.backend.domain.place.Place;
import com.tmd.backend.domain.place.PlacePetPolicy;
import com.tmd.backend.domain.place.policy.AccessScope;
import com.tmd.backend.domain.place.policy.PetPolicyAnalysis;
import com.tmd.backend.domain.place.policy.PolicyOrigin;
import com.tmd.backend.domain.place.policy.WeightLimitType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.*;

@DataJpaTest
@Import(QuerydslConfig.class)
class PlacePetPolicyRepositoryTest {
    @Autowired TestEntityManager em;
    @Autowired PlacePetPolicyRepository repository;

    @Test
    void automaticOriginIsPersistedAndCanBeUpdated() {
        Place place = persistPlace();
        em.persist(PlacePetPolicy.from(place, analysis(place, AccessScope.ALL)));
        em.flush();
        em.clear();

        PlacePetPolicy loaded = repository.findByPlaceId(place.getId()).orElseThrow();
        assertThat(loaded.getPolicyOrigin()).isEqualTo(PolicyOrigin.AUTO);
        loaded.update(analysis(place, AccessScope.NONE));
        assertThat(loaded.getAccessScope()).isEqualTo(AccessScope.NONE);
    }

    @Test
    void manualOriginWrittenByReviewSqlSurvivesReloadAndBlocksAutomaticUpdates() {
        assertProtectedAfterSqlUpdate("'MANUAL'");
    }

    @Test
    void legacyNullOriginSurvivesReloadAndBlocksAutomaticUpdates() {
        assertProtectedAfterSqlUpdate("NULL");
    }

    private void assertProtectedAfterSqlUpdate(String originSql) {
        Place place = persistPlace();
        PlacePetPolicy policy = em.persistAndFlush(PlacePetPolicy.from(place, analysis(place, AccessScope.ALL)));
        em.getEntityManager().createNativeQuery("UPDATE place_pet_policy SET policy_origin=" + originSql + " WHERE id=:id")
            .setParameter("id", policy.getId()).executeUpdate();
        em.clear();

        PlacePetPolicy loaded = repository.findByPlaceId(place.getId()).orElseThrow();
        assertThat(loaded.canAutoUpdate()).isFalse();
        assertThatThrownBy(() -> loaded.update(analysis(place, AccessScope.NONE)))
            .isInstanceOf(IllegalStateException.class);
        assertThat(loaded.getAccessScope()).isEqualTo(AccessScope.ALL);
    }

    @Test
    void concurrentManualReviewCannotBeOverwrittenByStaleAutomaticUpdate() {
        Place place = persistPlace();
        PlacePetPolicy loaded = em.persistAndFlush(PlacePetPolicy.from(place, analysis(place, AccessScope.ALL)));
        em.getEntityManager().createNativeQuery(
            "UPDATE place_pet_policy SET policy_origin='MANUAL', version=version+1 WHERE id=:id")
            .setParameter("id", loaded.getId()).executeUpdate();

        loaded.update(analysis(place, AccessScope.NONE));
        assertThatThrownBy(() -> em.flush()).isInstanceOf(jakarta.persistence.OptimisticLockException.class);
    }

    private Place persistPlace() {
        return em.persist(Place.create("test-policy", null, null, null, "장소", 127.0, 37.0,
            null, null, "version", null, null, null, null, null));
    }

    private PetPolicyAnalysis analysis(Place place, AccessScope scope) {
        return new PetPolicyAnalysis(place.getId(), scope, null, null, null, null, WeightLimitType.UNKNOWN,
            null, null, null, null, null, null);
    }
}
