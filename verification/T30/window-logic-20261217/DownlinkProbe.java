import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.space.downlink.DownlinkPlanner;
import com.runisys.orbit.spacevisibility.domain.space.downlink.IlluminationRequirement;
import com.runisys.orbit.spacevisibility.domain.space.geometry.GroundStationCoordinate;
import com.runisys.orbit.spacevisibility.domain.space.geometry.GroundStationGeometry;
import com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import com.runisys.orbit.spacevisibility.domain.space.orbit.SpaceOrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.window.TimeInterval;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

/**
 * 窗口计算说明第四版修订的核验探针（地面站可见计算）。只读取产品类，不修改任何产品代码。
 * 用虚构站址和虚构卫星调用真实下传规划器，分别在“不限光照”和“要求本影”两种光照要求下求窗口，
 * 并复算每条窗口首末采样点的站点仰角与光照状态，说明边界由哪个条件决定。
 */
public final class DownlinkProbe {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-01-02T00:00:00Z");
    private static final double COARSE = 30.0;
    private static final double FINE = 1.0;
    private static final double MIN_EVENT = 30.0;
    /** 站点保存的最小观测角（双侧视场角），实际几何计算使用其一半。 */
    private static final double CONFIGURED_MIN_ELEVATION = 10.0;
    private static final double MAX_ELEVATION = 90.0;
    private static final double PRE_GUARD = 300.0;
    private static final double POST_GUARD = 0.0;
    private static final double ALLOWED_GAP = 0.0;

    private DownlinkProbe() {
    }

    public static void main(String[] args) {
        GroundStationCoordinate station = new GroundStationCoordinate(116.0, 40.0, 50.0);
        OrbitStateProvider satellite = SpaceOrbitStateProvider.fromElements(7530612.0, 0.00085, 64.8,
                120.0, 270.0, 30.0, START, 10.0);
        double effectiveMinElevation = CONFIGURED_MIN_ELEVATION <= 0.0 ? 0.0 : CONFIGURED_MIN_ELEVATION * 0.5;
        System.out.println("== STEP0 inputs ==");
        System.out.println(String.format(Locale.ROOT,
                "station lon=%.2f lat=%.2f h=%.0f m; configuredMinElevation=%.1f deg effectiveMinElevation=%.1f deg maxElevation=%.1f deg",
                116.0, 40.0, 50.0, CONFIGURED_MIN_ELEVATION, effectiveMinElevation, MAX_ELEVATION));

        System.out.println("== STEP1 windows requirement=ANY ==");
        List<TimeInterval> any = DownlinkPlanner.planEffectiveWindows(satellite, station, START, END,
                COARSE, FINE, CONFIGURED_MIN_ELEVATION, MAX_ELEVATION, PRE_GUARD, POST_GUARD, ALLOWED_GAP,
                IlluminationRequirement.ANY, MIN_EVENT, SolarGeometry.DEFAULT_SUN_ANGULAR_RADIUS_DEG);
        printWindows(satellite, station, any, effectiveMinElevation);

        System.out.println("== STEP2 windows requirement=SHADOW (pre-guard 300 s) ==");
        List<TimeInterval> shadow = DownlinkPlanner.planEffectiveWindows(satellite, station, START, END,
                COARSE, FINE, CONFIGURED_MIN_ELEVATION, MAX_ELEVATION, PRE_GUARD, POST_GUARD, ALLOWED_GAP,
                IlluminationRequirement.SHADOW, MIN_EVENT, SolarGeometry.DEFAULT_SUN_ANGULAR_RADIUS_DEG);
        printWindows(satellite, station, shadow, effectiveMinElevation);
    }

    /** 打印每条窗口的起止、时长，并复算窗口首末采样点的仰角与卫星光照。 */
    private static void printWindows(OrbitStateProvider satellite, GroundStationCoordinate station,
                                     List<TimeInterval> windows, double effectiveMinElevation) {
        System.out.println("index startUtc endUtc durSec elevStart elevEnd illumStart illumEnd");
        for (int i = 0; i < windows.size(); i++) {
            TimeInterval window = windows.get(i);
            Instant start = START.plusNanos(Math.round(window.getStartSec() * 1e9));
            Instant end = START.plusNanos(Math.round(window.getEndSec() * 1e9));
            System.out.println(String.format(Locale.ROOT, "%d %s %s %.1f %.4f %.4f %s %s",
                    i + 1, start, end, window.durationSec(),
                    elevation(satellite, station, start), elevation(satellite, station, end),
                    illumination(satellite, start), illumination(satellite, end)));
        }
    }

    private static double elevation(OrbitStateProvider satellite, GroundStationCoordinate station, Instant instant) {
        return GroundStationGeometry.elevationDegFromEcef(station,
                GroundStationGeometry.eciToEcef(satellite.positionAt(instant), instant));
    }

    private static String illumination(OrbitStateProvider satellite, Instant instant) {
        IlluminationState state = SolarGeometry.illumination(satellite.positionAt(instant), instant);
        return state == null ? "-" : state.name();
    }
}
