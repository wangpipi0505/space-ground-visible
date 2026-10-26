package com.runisys.orbit.spacevisibility.application.space;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.runisys.orbit.spacevisibility.application.space.contract.SpacePlanningModels;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadType;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.SatelliteEntity;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.TargetEntity;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collections;
import org.junit.jupiter.api.Test;

/** 验证目标观测与对地资料 profile 同时存在时，始终选择对空载荷。 */
class PlanningFacadeServicePayloadTest {

    @Test
    void usesSpaceProfileWhenGroundProfileWasMostRecentlySaved() {
        ReferenceDataService referenceDataService = mock(ReferenceDataService.class);
        OrbitStateProviderFactory orbitStateProviderFactory = mock(OrbitStateProviderFactory.class);
        PayloadConstraintFactory payloadConstraintFactory = mock(PayloadConstraintFactory.class);
        VisibilityPlanningService visibilityPlanningService = new VisibilityPlanningService(Runnable::run, 1);

        SatelliteEntity observerSatellite = new SatelliteEntity();
        observerSatellite.setId(1L);
        observerSatellite.setName("观测星");
        observerSatellite.setPayloadJson("dual-profile");
        TargetEntity target = new TargetEntity();
        target.setId(2L);
        target.setName("目标");
        target.setEpochTime(LocalDateTime.of(2026, 1, 1, 0, 0));
        OrbitStateProvider observerOrbit = instant -> new Vector3(7_000_000.0, 0.0, 0.0);
        OrbitStateProvider targetOrbit = instant -> new Vector3(7_000_000.0, 1_000_000.0, 0.0);

        when(referenceDataService.findSatellites(Collections.singletonList(1L)))
                .thenReturn(Collections.singletonList(observerSatellite));
        when(referenceDataService.findTargets(eq(Collections.singletonList(2L)), any(), any(), any(), any()))
                .thenReturn(Collections.singletonList(target));
        when(referenceDataService.findTargetsByIds(Collections.singletonList(2L)))
                .thenReturn(Collections.singletonList(target));
        when(orbitStateProviderFactory.fromSatellite(any())).thenReturn(observerOrbit);
        when(orbitStateProviderFactory.fromTarget(any())).thenReturn(targetOrbit);
        when(payloadConstraintFactory.parseProfile("dual-profile", PayloadType.SPACE))
                .thenReturn(PayloadConstraint.space(0.0, 4_000_000.0, null, null, null, null,
                        0.0, 0.0, null));
        PlanningCatalogSnapshotService snapshots = mock(PlanningCatalogSnapshotService.class);
        PlanningFacadeService service =
                new PlanningFacadeService(
                        referenceDataService,
                        snapshots,
                        orbitStateProviderFactory,
                        payloadConstraintFactory,
                        visibilityPlanningService,
                        new DownlinkPlanningService(Runnable::run, 1),
                        new PlanningTaskService(Runnable::run, 2L),
                        mock(VisibilityTaskResultService.class),
                        300.0,
                        0.0,
                        0.0,
                        10.0,
                        87.0,
                        14L,
                        "23340");
        SpacePlanningModels.VisibilityPlanRequest request = new SpacePlanningModels.VisibilityPlanRequest();
        request.setObserverSatelliteIds(Collections.singletonList(1L));
        request.setTargetIds(Collections.singletonList(2L));
        request.setStartTime(Instant.parse("2026-01-01T00:00:00Z"));
        request.setEndTime(Instant.parse("2026-01-01T00:00:01Z"));
        request.setCoarseStepSec(1.0);
        request.setFineStepSec(1.0);

        com.fasterxml.jackson.databind.ObjectMapper json =
                new com.fasterxml.jackson.databind.ObjectMapper()
                        .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        com.fasterxml.jackson.databind.node.ObjectNode n = json.createObjectNode();
        n.set("request", json.valueToTree(request));
        n.putArray("satellites").add(json.valueToTree(observerSatellite));
        n.putArray("targets").add(json.valueToTree(target));
        n.set(
                "filterBreakdown",
                json.valueToTree(
                        new SpacePlanningModels.TargetFilterBreakdownResponse(1, 1, 1, 1)));
        when(snapshots.visibility(any(), any(), any()))
                .thenReturn(new PlanningInputSnapshot(json, n));
        service.planVisibility(request);

        verify(payloadConstraintFactory).parseProfile("dual-profile", PayloadType.SPACE);
        verify(payloadConstraintFactory, never()).parse("dual-profile");
    }
}
