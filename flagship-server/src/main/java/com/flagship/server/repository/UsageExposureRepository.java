package com.flagship.server.repository;

import com.flagship.core.model.Environment;
import com.flagship.server.entity.UsageExposure;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UsageExposureRepository extends JpaRepository<UsageExposure, Long> {

    /** Rows of [variation, number of different users who saw it]. */
    @Query("select e.variation, count(distinct e.userHash) from UsageExposure e "
            + "where e.projectKey = :project and e.environment = :env and e.flagKey = :flag "
            + "group by e.variation")
    List<Object[]> countUsersByVariation(@Param("project") String project,
                                         @Param("env") Environment env,
                                         @Param("flag") String flag);

    /** Rows of [variation, number of users who saw it and later reached the goal]. */
    @Query("select e.variation, count(distinct e.userHash) from UsageExposure e "
            + "where e.projectKey = :project and e.environment = :env and e.flagKey = :flag "
            + "and exists (select 1 from GoalEvent g where g.projectKey = e.projectKey "
            + "and g.environment = e.environment and g.goal = :goal "
            + "and g.userHash = e.userHash and g.occurredAt >= e.occurredAt) "
            + "group by e.variation")
    List<Object[]> countConvertedUsersByVariation(@Param("project") String project,
                                                  @Param("env") Environment env,
                                                  @Param("flag") String flag,
                                                  @Param("goal") String goal);

    /** Rows of [flag key, time of the latest exposure] for every flag of the project (all environments). */
    @Query("select e.flagKey, max(e.occurredAt) from UsageExposure e "
            + "where e.projectKey = :project group by e.flagKey")
    List<Object[]> lastExposureByFlag(@Param("project") String project);
}