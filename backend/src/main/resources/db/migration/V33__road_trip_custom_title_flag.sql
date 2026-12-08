-- A trip name is optional. Only a name the user typed is "custom"; every other trip is shown with a name calculated
-- from its stops (or its mode and date for a GPS recording), so the stored title is just a fallback for exports.
ALTER TABLE road_trip_entry ADD COLUMN title_is_custom BOOLEAN NOT NULL DEFAULT FALSE;

-- A city trip keeps a typed name only when it differs from the name the server would have calculated.
UPDATE road_trip_entry t
   SET title_is_custom = TRUE
 WHERE t.capture_mode = 'HISTORICAL_CITIES'
   AND t.title <> left(COALESCE(
        (SELECT string_agg(e.canonical_name, ' → ' ORDER BY s.ordinal)
           FROM road_trip_city_stop s JOIN geo_entity e ON e.id = s.city_geo_entity_id
          WHERE s.road_trip_id = t.id AND s.user_id = t.user_id), 'Trip'), 160);

-- A GPS recording was named by the app ("Trip name" in the UI language) unless the user typed something else.
UPDATE road_trip_entry
   SET title_is_custom = TRUE
 WHERE capture_mode = 'GPS_RECORDING'
   AND title NOT IN ('Trip name', 'Nazwa podróży', 'Reisename', 'Nombre del viaje', 'Nom du voyage', 'Nome del viaggio', 'Nome da viagem');
