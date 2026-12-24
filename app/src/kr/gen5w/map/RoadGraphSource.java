package kr.gen5w.map;

/**
 * Abstract read-only road-network graph source used by offline HUD map matching.
 * Implementations exist for compiled compact map packs (G5M1) and OEM HAF probes.
 */
public interface RoadGraphSource {
    int HWY_LOCAL = 0;
    int HWY_ARTERIAL = 1;
    int HWY_EXPRESSWAY = 2;

    int ATTR_TUNNEL = 1 << 0;
    int ATTR_OVERPASS = 1 << 1;
    int ATTR_UNDERPASS = 1 << 2;
    int ATTR_BRIDGE = 1 << 3;
    int ATTR_ROTARY = 1 << 4;

    /** One confirmed phone maneuver in this source's current graph. Consume
     * during the same lookup; portable parcel edge IDs are not durable IDs. */
    final class RouteStep {
        public final RoadGraphSource source;
        public final EdgeMatch start;
        public final int approachEdgeId, exitEdgeId;
        public final boolean roundabout;

        public RouteStep(RoadGraphSource source, EdgeMatch start, int approachEdgeId, int exitEdgeId) {
            this(source, start, approachEdgeId, exitEdgeId, false);
        }
        public RouteStep(RoadGraphSource source, EdgeMatch start, int approachEdgeId, int exitEdgeId,
                boolean roundabout) {
            this.source = source;
            this.start = start;
            this.approachEdgeId = approachEdgeId;
            this.exitEdgeId = exitEdgeId;
            this.roundabout = roundabout;
        }
    }

    final class EdgeMatch {
        public final int edgeId;
        public final int nodeFrom;
        public final int nodeTo;
        public final String roadName;
        public final float headingDeg;
        public final double distanceToNodeToM;
        public final double crossTrackErrorM;
        public final int laneCount;
        public final int[][] laneAngles;
        public final int highwayClass;
        public final float confidence;
        public final int linkAttrs;
        public final String intersectionName;

        public EdgeMatch(
                int edgeId,
                int nodeFrom,
                int nodeTo,
                String roadName,
                float headingDeg,
                double distanceToNodeToM,
                double crossTrackErrorM,
                int laneCount,
                int[][] laneAngles,
                int highwayClass,
                float confidence) {
            this(edgeId, nodeFrom, nodeTo, roadName, headingDeg, distanceToNodeToM,
                    crossTrackErrorM, laneCount, laneAngles, highwayClass, confidence, 0);
        }

        public EdgeMatch(
                int edgeId,
                int nodeFrom,
                int nodeTo,
                String roadName,
                float headingDeg,
                double distanceToNodeToM,
                double crossTrackErrorM,
                int laneCount,
                int[][] laneAngles,
                int highwayClass,
                float confidence,
                int linkAttrs) {
            this(edgeId, nodeFrom, nodeTo, roadName, headingDeg, distanceToNodeToM,
                    crossTrackErrorM, laneCount, laneAngles, highwayClass, confidence, linkAttrs, "");
        }

        public EdgeMatch(
                int edgeId,
                int nodeFrom,
                int nodeTo,
                String roadName,
                float headingDeg,
                double distanceToNodeToM,
                double crossTrackErrorM,
                int laneCount,
                int[][] laneAngles,
                int highwayClass,
                float confidence,
                int linkAttrs,
                String intersectionName) {
            this.edgeId = edgeId;
            this.nodeFrom = nodeFrom;
            this.nodeTo = nodeTo;
            this.roadName = roadName == null ? "" : roadName;
            this.headingDeg = headingDeg;
            this.distanceToNodeToM = distanceToNodeToM;
            this.crossTrackErrorM = crossTrackErrorM;
            this.laneCount = laneCount;
            this.laneAngles = laneAngles;
            this.highwayClass = highwayClass;
            this.confidence = confidence;
            this.linkAttrs = linkAttrs;
            this.intersectionName = intersectionName == null ? "" : intersectionName;
        }
    }

    final class NodeSpokes {
        public final int nodeId;
        public final float incomingHeadingDeg;
        public final float[] outgoingBearingsDeg;
        public final String[] outgoingRoadNames;
        public final int[] outgoingEdgeIds;
        public final boolean roundabout;
        public final double walkedDistanceM;
        public final EdgeMatch approachEdge;
        public final int[] outgoingLinkAttrs;

        public NodeSpokes(
                int nodeId,
                float incomingHeadingDeg,
                float[] outgoingBearingsDeg,
                String[] outgoingRoadNames,
                int[] outgoingEdgeIds,
                boolean roundabout,
                double walkedDistanceM,
                EdgeMatch approachEdge) {
            this(nodeId, incomingHeadingDeg, outgoingBearingsDeg, outgoingRoadNames,
                    outgoingEdgeIds, roundabout, walkedDistanceM, approachEdge, null);
        }

        public NodeSpokes(
                int nodeId,
                float incomingHeadingDeg,
                float[] outgoingBearingsDeg,
                String[] outgoingRoadNames,
                int[] outgoingEdgeIds,
                boolean roundabout,
                double walkedDistanceM,
                EdgeMatch approachEdge,
                int[] outgoingLinkAttrs) {
            this.nodeId = nodeId;
            this.incomingHeadingDeg = incomingHeadingDeg;
            this.outgoingBearingsDeg = outgoingBearingsDeg;
            this.outgoingRoadNames = outgoingRoadNames;
            this.outgoingEdgeIds = outgoingEdgeIds;
            this.roundabout = roundabout;
            this.walkedDistanceM = walkedDistanceM;
            this.approachEdge = approachEdge;
            this.outgoingLinkAttrs = outgoingLinkAttrs;
        }
    }

    boolean isAvailable();

    /**
     * Stock guide value the map stores for leaving {@code approachEdgeId} into {@code exitEdgeId} at the node
     * between them: uHafRgCode in the low 16 bits (plus {@link HafGuideCodes#W0_BIT11}), or
     * {@link HafGuideCodes#NO_RECORD} / {@link HafGuideCodes#NO_DATA}.
     */
    int guideCode(int approachEdgeId, int exitEdgeId);

    /**
     * What the signs say for leaving {@code approachEdgeId} into {@code exitEdgeId}, comma separated ("과천,서울";
     * the name of the road or place where there is no signboard), or "" when the map stores nothing.
     */
    String signNames(int approachEdgeId, int exitEdgeId);

    /**
     * True when one stock guide record of {@code approachEdgeId} lists both exits. Such a record covers a junction of
     * several nodes: it lists the short link inside it and the road that link leads to.
     */
    boolean sameGuide(int approachEdgeId, int exitA, int exitB);

    /** The directed edge entered at its start (distanceToNodeToM is its whole length), or null when unknown. */
    EdgeMatch edgeStart(int edgeId);

    EdgeMatch snap(VehiclePose pose, double maxDistM, double maxHeadingDiffDeg);

    /**
     * The best {@code maxCount} edges the pose could be on, best score first; the first one is what
     * {@link #snap} returns. A frontage or service road a few metres from the main road can win the snap by
     * a metre, so callers that cannot accept the first edge look at the next ones.
     */
    java.util.List<EdgeMatch> snapCandidates(
            VehiclePose pose, double maxDistM, double maxHeadingDiffDeg, int maxCount);

    NodeSpokes walkToJunction(
            EdgeMatch start,
            double targetDistanceM,
            double toleranceM,
            String preferredAfterRoad);

    /**
     * The next branching node strictly beyond {@code afterWalkedM} on the same walk as {@link #walkToJunction}
     * (same start, same continuation rule), searching no farther than {@code maxWalkedM}. There is no target
     * window: walkToJunction gives up as soon as a plain stretch runs past its target+tolerance, so asking it
     * for "the junction after this one" fails whenever the next junction is more than a few metres away.
     */
    NodeSpokes walkToNextJunction(
            EdgeMatch start,
            double afterWalkedM,
            double maxWalkedM,
            String preferredAfterRoad);
}
