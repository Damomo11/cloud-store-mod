package dev.cloudflight;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.util.List;

/** The exact union of the player's Litematica boxes. No schematic data is sent. */
public record WarehouseArea(String dimension, List<Region> boxes) {
    public record Corner(int x, int y, int z) {
        @Override public String toString() { return x + " " + y + " " + z; }
    }

    public record Region(Corner min, Corner max) {
        public static Region between(Corner a, Corner b) {
            return new Region(new Corner(Math.min(a.x,b.x),Math.min(a.y,b.y),Math.min(a.z,b.z)),
                new Corner(Math.max(a.x,b.x),Math.max(a.y,b.y),Math.max(a.z,b.z)));
        }
        private static double gap(double value, int min, int max) {
            double block = Math.floor(value);
            return Math.max(0, Math.max(min - block, block - max));
        }
        double distanceSquared(FlightData.Point p) {
            double dx = gap(p.x(),min.x,max.x), dy = gap(p.y(),min.y,max.y), dz = gap(p.z(),min.z,max.z);
            return dx * dx + dy * dy + dz * dz;
        }
    }

    public WarehouseArea {
        boxes = List.copyOf(boxes);
        if (boxes.isEmpty()) throw new IllegalArgumentException("请先在投影模组中选定区域");
        if (boxes.size() > 64) throw new IllegalArgumentException("子区域超过 64 个，请分批选取");
    }

    public boolean inRange(String world, FlightData.Point player) {
        if (!dimension.equals(world)) return false;
        double d = boxes.stream().mapToDouble(box -> box.distanceSquared(player)).min().orElseThrow();
        return d > 0 && d <= 400;
    }

    JsonObject body(String owner, String request) {
        JsonObject body = new JsonObject();
        body.addProperty("ownerUuid",owner);
        body.addProperty("requestId",request);
        body.add("area", new Gson().toJsonTree(this));
        return body;
    }

    public record Approval(WarehouseArea area, String requestId, String token) {}

    /** A TSL invitation can precede the next /me poll. Hold its paired command
     * briefly and consume it only on fresh evidence of the exact trip. */
    static final class Visits {
        final Approval approval;
        final String player, courier;
        private TeleportRequests.Request pending;
        private long deadline, acceptedTrip;

        Visits(Approval approval, String player, String courier) {
            this.approval = approval;
            this.player = player;
            this.courier = courier;
        }

        boolean isCourier(TeleportRequests.Request request) {
            return request.direction() == TeleportRequests.Direction.COME && courier.equalsIgnoreCase(request.player());
        }

        void hold(TeleportRequests.Request request, long now) {
            if (isCourier(request)) {
                pending = request;
                deadline = now + 12000;
            }
        }

        TeleportRequests.Request take(JsonObject active, long now) {
            if (pending == null) return null;
            if (now > deadline) { pending = null; return null; }
            if (!"area-deposit".equals(HubCloudApi.text(active,"type",""))
                    || !approval.requestId.equals(HubCloudApi.text(active,"requestId",""))
                    || !courier.equalsIgnoreCase(HubCloudApi.text(active,"botName",""))
                    || !player.equalsIgnoreCase(HubCloudApi.text(active,"username",""))
                    || !player.equalsIgnoreCase(HubCloudApi.text(active,"targetUsername",""))
                    || !"tpa".equals(HubCloudApi.text(active,"phase","")) || HubCloudApi.flag(active,"stopping")) return null;
            long trip = HubCloudApi.number(active,"trip",0);
            var request = pending;
            pending = null;
            if (trip <= acceptedTrip) return null;
            acceptedTrip = trip;
            return request;
        }
    }
}
