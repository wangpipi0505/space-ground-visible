package com.runisys.orbit.spacevisibility.application.space;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** 隔离Spring/H2验证全部运行查询与隐藏字段，不接触部署数据库。 */
@SpringBootTest(
        properties = "spring.datasource.url=jdbc:h2:mem:c05_active;MODE=MySQL;DB_CLOSE_DELAY=-1")
class ActiveReferenceQueriesTest {
    @Autowired ReferenceDataService refs;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test
    void everyReferenceProjectionOmitsDeletedAndRestoreReappears() throws Exception {
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_) VALUES(9999,'SAT-C05','冻结星','KEPLER_6')");
        jdbc.update(
                "INSERT INTO ZG_XZ_MANAGE_TARGET(ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,BELONG_) VALUES(9998,'TAR-C05','冻结目标','KEPLER_6','C05')");
        jdbc.update(
                "INSERT INTO ZG_STATION(ID_,CATALOG_KEY_,NAME_,LONGITUDE_,LATITUDE_,HEIGHT_) VALUES('C05','STA-C05','冻结站',100,30,0)");
        jdbc.update("UPDATE ZG_XZ_MANAGE SET DELETED_=1");
        jdbc.update("UPDATE ZG_XZ_MANAGE_TARGET SET DELETED_=1");
        jdbc.update("UPDATE ZG_STATION SET DELETED_=1");
        assertThat(refs.findSatellites(Collections.singletonList(9999L))).isEmpty();
        assertThat(refs.findStations(Collections.singletonList("C05"))).isEmpty();
        assertThat(refs.findTargetsByIds(Collections.singletonList(9998L))).isEmpty();
        assertThatThrownBy(() -> refs.requireSatellite(9999L)).hasMessageContaining("不存在");
        assertThat(refs.allSatellites()).isEmpty();
        assertThat(refs.allStations()).isEmpty();
        assertThat(refs.allSatelliteOptions()).isEmpty();
        assertThat(refs.satellitePage(1, 20, null).getTotal()).isZero();
        assertThat(refs.findTargets(null, null, null, null, null)).isEmpty();
        assertThat(refs.belongOptions()).isEmpty();
        assertThat(refs.findTargetPage(null, null, null, null, null, null, null, 1, 20).getTotal())
                .isZero();
        assertThat(
                        refs.findTargetPage(null, null, null, null, null, null, "a", 1, 20)
                                .getTargetIds())
                .isEmpty();
        assertThat(
                        refs.buildTargetFilterBreakdown(
                                        null, null, null, null, null, null, 0, 0, 14)
                                .getBelongsHit())
                .isZero();
        jdbc.update("UPDATE ZG_XZ_MANAGE SET DELETED_=0");
        jdbc.update("UPDATE ZG_XZ_MANAGE_TARGET SET DELETED_=0");
        jdbc.update("UPDATE ZG_STATION SET DELETED_=0");
        assertThat(refs.allSatellites()).hasSize(1);
        assertThat(refs.allStations()).hasSize(1);
        assertThat(refs.findTargetsForPlanning(null, null, null, null, null, null, null))
                .hasSize(1);
        assertThat(
                        refs.findTargetPage(null, null, null, null, null, null, null, 1, 20)
                                .getTargetIds())
                .containsExactly(9998L);
        assertThat(refs.belongOptions()).hasSize(1);
        assertThat(
                        json.writeValueAsString(
                                refs.findTargetsByIds(Collections.singletonList(9998L)).get(0)))
                .doesNotContain("catalogKey", "rowVersion", "deleted");
        assertThat(json.writeValueAsString(refs.allStations().get(0)))
                .doesNotContain("catalogKey", "rowVersion", "deleted");
        assertThat(json.writeValueAsString(refs.allSatellites().get(0)))
                .doesNotContain("catalogKey", "rowVersion", "deleted");
    }
}
