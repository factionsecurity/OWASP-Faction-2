package com.faction.clientportal.repository;

import com.faction.clientportal.model.AiProviderConfig;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface AiProviderConfigRepository extends JpaRepository<AiProviderConfig, String> {

    /** Locks every provider row, so two concurrent "Make default" calls can't both leave a default. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM AiProviderConfig c")
    List<AiProviderConfig> findAllForUpdate();
}
