package org.zalava.modules.time;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.zalava.api.InvocationContext;
import org.zalava.api.extensions.surfaces.SurfaceAccessPolicy;
import org.zalava.api.extensions.surfaces.SurfaceActionDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceActionField;
import org.zalava.api.extensions.surfaces.SurfaceActionRequest;
import org.zalava.api.extensions.surfaces.SurfaceActionResult;
import org.zalava.api.extensions.surfaces.SurfaceApiVersion;
import org.zalava.api.extensions.surfaces.SurfaceDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceItem;
import org.zalava.api.extensions.surfaces.SurfaceSection;
import org.zalava.api.extensions.surfaces.SurfaceSnapshot;
import org.zalava.api.extensions.surfaces.ZalavaSurfaceExtension;

final class TimeSurfaceExtension implements ZalavaSurfaceExtension {

  static final String SURFACE_ID = "world-clock";
  static final String ACTION_SELECT_ZONE = "select-zone";
  static final String ACTION_RESET_ZONE = "reset-zone";
  static final String FIELD_ZONE_ID = "zoneId";

  private static final int MAX_ACTOR_PREFERENCES = 256;
  private static final ZoneId DEFAULT_ZONE = ZoneId.of("UTC");
  private static final List<String> PRESET_ZONES =
      List.of("UTC", "Europe/Madrid", "Europe/London", "America/New_York", "Asia/Tokyo");
  private static final DateTimeFormatter DISPLAY_FORMAT =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  private final Clock clock;
  private final SurfaceDescriptor descriptor;
  private final Map<String, ZoneId> preferredZones;

  TimeSurfaceExtension() {
    this(Clock.systemUTC());
  }

  TimeSurfaceExtension(Clock clock) {
    this.clock = clock == null ? Clock.systemUTC() : clock;
    this.descriptor =
        new SurfaceDescriptor(
            SURFACE_ID,
            SurfaceApiVersion.V1,
            "World Clock",
            "Inspect the current time in a selected IANA time zone and switch between quick zones.",
            SurfaceAccessPolicy.AUTHENTICATED_ACTOR,
            List.of(
                new SurfaceActionDescriptor(
                    ACTION_SELECT_ZONE,
                    "Show zone",
                    false,
                    false,
                    List.of(new SurfaceActionField(FIELD_ZONE_ID, "IANA time zone", "text", true))),
                new SurfaceActionDescriptor(ACTION_RESET_ZONE, "Reset to UTC", false, false)));
    this.preferredZones =
        new LinkedHashMap<>(16, 0.75f, true) {
          @Override
          protected boolean removeEldestEntry(Map.Entry<String, ZoneId> eldest) {
            return size() > MAX_ACTOR_PREFERENCES;
          }
        };
  }

  @Override
  public SurfaceDescriptor descriptor() {
    return descriptor;
  }

  @Override
  public SurfaceSnapshot render(InvocationContext context) {
    return renderSnapshot(context, "");
  }

  @Override
  public SurfaceActionResult handleAction(SurfaceActionRequest request) {
    String actorKey = actorKey(request.context());
    return switch (request.actionId()) {
      case ACTION_SELECT_ZONE -> selectZone(actorKey, request);
      case ACTION_RESET_ZONE -> resetZone(actorKey, request.context());
      default -> SurfaceActionResult.rejected("Unsupported action: " + request.actionId());
    };
  }

  private SurfaceActionResult selectZone(String actorKey, SurfaceActionRequest request) {
    String rawZone = request.values().get(FIELD_ZONE_ID);
    if (rawZone == null || rawZone.isBlank()) {
      return SurfaceActionResult.validationFailed(
          "Time zone is required.", Map.of(FIELD_ZONE_ID, "Provide a valid IANA time zone."));
    }
    String trimmed = rawZone.trim();
    ZoneId zone;
    try {
      zone = ZoneId.of(trimmed);
    } catch (DateTimeException ex) {
      return SurfaceActionResult.validationFailed(
          "Unknown IANA time zone: " + trimmed, Map.of(FIELD_ZONE_ID, "Unknown IANA time zone."));
    }
    synchronized (preferredZones) {
      if (DEFAULT_ZONE.equals(zone)) {
        preferredZones.remove(actorKey);
      } else {
        preferredZones.put(actorKey, zone);
      }
    }
    String message = "Display time zone set to " + zone.getId() + ".";
    return SurfaceActionResult.accepted(message, renderSnapshot(request.context(), message));
  }

  private SurfaceActionResult resetZone(String actorKey, InvocationContext context) {
    synchronized (preferredZones) {
      preferredZones.remove(actorKey);
    }
    String message = "Reset display time zone to UTC.";
    return SurfaceActionResult.accepted(message, renderSnapshot(context, message));
  }

  private SurfaceSnapshot renderSnapshot(InvocationContext context, String statusMessage) {
    Instant now = clock.instant();
    ZoneId selectedZone = selectedZoneFor(actorKey(context));
    ZonedDateTime selectedZoned = now.atZone(selectedZone);

    List<SurfaceItem> selectedItems =
        List.of(
            SurfaceItem.keyValue("zone", "Time zone", selectedZone.getId()),
            SurfaceItem.keyValue("local-time", "Local time", selectedZoned.format(DISPLAY_FORMAT)),
            SurfaceItem.keyValue("offset", "UTC offset", selectedZoned.getOffset().toString()),
            SurfaceItem.keyValue("utc-instant", "UTC instant", now.toString()));

    List<SurfaceItem> presetItems = new ArrayList<>(PRESET_ZONES.size());
    for (String zoneId : PRESET_ZONES) {
      ZonedDateTime zoned = now.atZone(ZoneId.of(zoneId));
      String itemId = "zone-" + zoneId.toLowerCase(Locale.ROOT).replace('/', '-');
      String formatted = zoned.format(DISPLAY_FORMAT);
      String offset = zoned.getOffset().toString();
      if (zoneId.equals(selectedZone.getId())) {
        if ("UTC".equals(zoneId)) {
          presetItems.add(
              new SurfaceItem(itemId, zoneId, formatted, "Selected · " + offset, "", "", Map.of()));
        } else {
          presetItems.add(
              SurfaceItem.actionable(
                  itemId,
                  zoneId,
                  formatted,
                  "Selected · " + offset,
                  ACTION_RESET_ZONE,
                  "Reset to UTC",
                  Map.of()));
        }
      } else {
        presetItems.add(
            SurfaceItem.actionable(
                itemId,
                zoneId,
                formatted,
                offset,
                ACTION_SELECT_ZONE,
                "Show zone",
                Map.of(FIELD_ZONE_ID, zoneId)));
      }
    }

    return SurfaceSnapshot.builder(descriptor)
        .summary("Current time in " + selectedZone.getId())
        .statusMessage(statusMessage)
        .addSection(SurfaceSection.keyValue("Selected time zone", selectedItems))
        .addSection(SurfaceSection.itemList("Quick time zones", presetItems))
        .build();
  }

  private ZoneId selectedZoneFor(String actorKey) {
    synchronized (preferredZones) {
      return preferredZones.getOrDefault(actorKey, DEFAULT_ZONE);
    }
  }

  private static String actorKey(InvocationContext context) {
    if (context == null || context.actorId() == null || context.actorId().isBlank()) {
      return "anonymous";
    }
    return context.actorId().trim();
  }
}
