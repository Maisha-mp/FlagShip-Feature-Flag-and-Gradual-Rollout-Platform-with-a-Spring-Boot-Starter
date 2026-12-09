package com.flagship.server.repository;

import com.flagship.server.entity.GoalEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GoalEventRepository extends JpaRepository<GoalEvent, Long> {
}