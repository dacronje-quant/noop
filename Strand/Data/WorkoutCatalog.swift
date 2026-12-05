import Foundation

/// The named-sport catalogue for the workout pickers (manual add/edit + live tracking), the Apple-side
/// mirror of Android's `WorkoutSport.all` (built from `ExerciseTypes.NAMES` + `EXTRA`). The two lists
/// MUST stay in lockstep , the stored `WorkoutRow.sport` is a cross-platform value (it round-trips
/// through CSV / Apple-Health export), so a sport named here must read identically on Android and
/// vice-versa.
///
/// Apple has no Health Connect, so unlike Android we carry no exercise-type int , just the display
/// name and whether a route makes sense (drives the "· GPS" hint and a sensible GPS default, parity
/// with Android's `Sport.isDistanceSport`). The names are DATA, not UI literals: they're persisted
/// verbatim as the sport label and must never be localised (a translated name would split one sport
/// into two). Free-text stays allowed everywhere , this catalogue is the suggestion set, not a
/// whitelist (#519).
enum WorkoutCatalog {

    /// The environment HealthKit should receive for a workout session. `either` resolves from whether
    /// a route was actually captured, rather than pretending every sport without GPS is indoors.
    enum Environment: String, Codable, Sendable {
        case indoor
        case outdoor
        case either
    }

    /// One selectable activity. `name` is the verbatim stored/display label.
    struct Sport: Identifiable, Hashable {
        let name: String
        /// Types where a route makes sense → GPS hint / default on.
        let isDistanceSport: Bool
        let environment: Environment
        var id: String { name }

        init(name: String, isDistanceSport: Bool, environment: Environment? = nil) {
            self.name = name
            self.isDistanceSport = isDistanceSport
            self.environment = environment ?? Self.environment(for: name, defaultsToOutdoor: isDistanceSport)
        }

        private static func environment(for name: String, defaultsToOutdoor: Bool) -> Environment {
            if defaultsToOutdoor { return .outdoor }
            if indoorSports.contains(name) { return .indoor }
            if outdoorSports.contains(name) { return .outdoor }
            return .either
        }

        private static let indoorSports: Set<String> = [
            "Treadmill run", "Treadmill walk", "Indoor cycle", "Pool swim", "Row machine",
            "Elliptical", "Strength", "Bodybuilding", "Weightlifting", "Powerlifting",
            "Calisthenics", "Stair climber", "Spinning", "Yoga", "Pilates", "Stretching",
            "Meditation", "Gaming",
        ]

        private static let outdoorSports: Set<String> = [
            "Golf", "Surfing", "Mountain biking", "Skateboarding", "Stand-up paddleboard",
            "Rucking", "Fishing", "Hunting", "Horseback riding", "Nordic walking",
            "Kiteboarding", "Motocross", "Disc golf", "Sailing", "Kayaking", "Snowshoeing",
        ]
    }

    /// Ordered to match Android `WorkoutSport.all`: common / distance first, the rest, the EXTRA
    /// sports HC has no type for (Padel , #77/#152), then the generic "Other" last. Distance flags
    /// mirror Android `ExerciseTypes.DISTANCE_TYPES`.
    static let all: [Sport] = [
        Sport(name: "Running", isDistanceSport: true),
        Sport(name: "Walking", isDistanceSport: true),
        Sport(name: "Hiking", isDistanceSport: true),
        Sport(name: "Cycling", isDistanceSport: true),
        Sport(name: "Open-water swim", isDistanceSport: true),
        Sport(name: "Rowing", isDistanceSport: true),
        Sport(name: "Treadmill run", isDistanceSport: false),
        // Indoor treadmill walk (#714). Distance off so GPS stays defaulted off, like Treadmill run.
        Sport(name: "Treadmill walk", isDistanceSport: false),
        Sport(name: "Indoor cycle", isDistanceSport: false),
        Sport(name: "Pool swim", isDistanceSport: false),
        Sport(name: "Row machine", isDistanceSport: false),
        Sport(name: "Elliptical", isDistanceSport: false),
        Sport(name: "Strength", isDistanceSport: false),
        // Bodybuilding (#714). A strength-style session with no route, so GPS off.
        Sport(name: "Bodybuilding", isDistanceSport: false),
        Sport(name: "Weightlifting", isDistanceSport: false),
        Sport(name: "HIIT", isDistanceSport: false),
        Sport(name: "Yoga", isDistanceSport: false),
        Sport(name: "Pilates", isDistanceSport: false),
        Sport(name: "Boxing", isDistanceSport: false),
        Sport(name: "Basketball", isDistanceSport: false),
        Sport(name: "Soccer", isDistanceSport: false),
        Sport(name: "Baseball", isDistanceSport: false),
        Sport(name: "Badminton", isDistanceSport: false),
        Sport(name: "Tennis", isDistanceSport: false),
        Sport(name: "Squash", isDistanceSport: false),
        Sport(name: "Racquetball", isDistanceSport: false),
        Sport(name: "Table tennis", isDistanceSport: false),
        Sport(name: "Volleyball", isDistanceSport: false),
        // Martial arts covers the user-requested Jiu-Jitsu plus karate/judo/MMA etc. (#768)
        Sport(name: "Martial arts", isDistanceSport: false),
        Sport(name: "Dancing", isDistanceSport: false),
        Sport(name: "Golf", isDistanceSport: false),
        Sport(name: "Climbing", isDistanceSport: false),
        Sport(name: "Stretching", isDistanceSport: false),
        // Snow sports cover ground → a route makes sense, so GPS defaults on. (#768)
        Sport(name: "Skiing", isDistanceSport: true),
        Sport(name: "Snowboarding", isDistanceSport: true),
        // EXTRA , no Health Connect type, still first-class here. (#77/#152, #768)
        Sport(name: "Padel", isDistanceSport: false),
        Sport(name: "Pickleball", isDistanceSport: false),
        // Bowling (D#850): light lane sport, no route, so GPS stays off.
        Sport(name: "Bowling", isDistanceSport: false),
        // #222 follow-up batch. Names + distance flags kept byte-identical to Android
        // WorkoutSport / ExerciseTypes (Ice Hockey closes a pre-existing Android-only gap). Only the
        // native-HC distance sports (paddling/sailing/skating/snowshoeing) default GPS on.
        Sport(name: "Ice Hockey", isDistanceSport: false),
        Sport(name: "American football", isDistanceSport: false),
        Sport(name: "Australian football", isDistanceSport: false),
        Sport(name: "Rugby", isDistanceSport: false),
        Sport(name: "Cricket", isDistanceSport: false),
        Sport(name: "Softball", isDistanceSport: false),
        Sport(name: "Handball", isDistanceSport: false),
        Sport(name: "Water polo", isDistanceSport: false),
        Sport(name: "Frisbee", isDistanceSport: false),
        Sport(name: "Surfing", isDistanceSport: false),
        Sport(name: "Kayaking", isDistanceSport: true),
        Sport(name: "Sailing", isDistanceSport: true),
        Sport(name: "Scuba diving", isDistanceSport: false),
        Sport(name: "Ice skating", isDistanceSport: false),
        Sport(name: "Inline skating", isDistanceSport: true),
        Sport(name: "Snowshoeing", isDistanceSport: true),
        Sport(name: "Gymnastics", isDistanceSport: false),
        Sport(name: "Fencing", isDistanceSport: false),
        Sport(name: "Calisthenics", isDistanceSport: false),
        Sport(name: "Stair climber", isDistanceSport: false),
        Sport(name: "Boot camp", isDistanceSport: false),
        Sport(name: "Lacrosse", isDistanceSport: false),
        Sport(name: "Field hockey", isDistanceSport: false),
        Sport(name: "CrossFit", isDistanceSport: false),
        Sport(name: "Kickboxing", isDistanceSport: false),
        Sport(name: "Mountain biking", isDistanceSport: false),
        Sport(name: "Skateboarding", isDistanceSport: false),
        Sport(name: "Stand-up paddleboard", isDistanceSport: false),
        Sport(name: "Spinning", isDistanceSport: false),
        Sport(name: "Jump rope", isDistanceSport: false),
        Sport(name: "Powerlifting", isDistanceSport: false),
        // Long-tail batch (names byte-identical to Android EXTRA). All map to a fallback HC type, GPS off.
        Sport(name: "Rucking", isDistanceSport: false),
        Sport(name: "Sand volleyball", isDistanceSport: false),
        Sport(name: "Archery", isDistanceSport: false),
        Sport(name: "Fishing", isDistanceSport: false),
        Sport(name: "Hunting", isDistanceSport: false),
        Sport(name: "Curling", isDistanceSport: false),
        Sport(name: "Netball", isDistanceSport: false),
        Sport(name: "Gaelic football", isDistanceSport: false),
        Sport(name: "Spikeball", isDistanceSport: false),
        // WHOOP-parity batch: activities in WHOOP's catalogue NOOP lacked. All ride EXTRA on Android
        // (no dedicated HC type) so GPS defaults off, like every other extra. Ordered to match.
        Sport(name: "Meditation", isDistanceSport: false),
        Sport(name: "Horseback riding", isDistanceSport: false),
        Sport(name: "Wheelchair", isDistanceSport: false),
        Sport(name: "Gaming", isDistanceSport: false),
        Sport(name: "Motor racing", isDistanceSport: false),
        // Asked for by a user. GPS off to match Android, where every EXTRA sport is built with
        // isDistanceSport = false regardless of whether it has a route (Mountain biking and Rucking
        // sit the same way). Worth revisiting for all of them together rather than singling this out.
        Sport(name: "Nordic walking", isDistanceSport: false),
        // WHOOP-parity batch 2 (twin of ExerciseTypes EXTRA). GPS off throughout, matching the
        // Android EXTRA convention.
        Sport(name: "Ballet", isDistanceSport: false),
        Sport(name: "Billiards", isDistanceSport: false),
        Sport(name: "Breakdancing", isDistanceSport: false),
        Sport(name: "Cheerleading", isDistanceSport: false),
        Sport(name: "Darts", isDistanceSport: false),
        Sport(name: "Disc golf", isDistanceSport: false),
        Sport(name: "Hurling/Camogie", isDistanceSport: false),
        Sport(name: "Jiu jitsu", isDistanceSport: false),
        Sport(name: "Judo", isDistanceSport: false),
        Sport(name: "Kiteboarding", isDistanceSport: false),
        Sport(name: "Motocross", isDistanceSport: false),
        Sport(name: "Muay Thai", isDistanceSport: false),
        Sport(name: "Paintball", isDistanceSport: false),
        Sport(name: "Parkour", isDistanceSport: false),
        Sport(name: "Polo", isDistanceSport: false),
        Sport(name: "Skydiving", isDistanceSport: false),
        Sport(name: "Other", isDistanceSport: false),
    ]

    /// The default sport for a live workout when the user starts one without picking , the generic
    /// "Other", matching Android `WorkoutSport.default`. (The auto-detector relabels detected bouts;
    /// this is only the manual-start fallback.)
    static let defaultSportName = "Other"

    /// Case-insensitive lookup of the suggestion matching a (possibly free-typed) label, or nil for
    /// an off-catalogue sport , which is still valid, just not in the suggestion set.
    static func sport(named name: String) -> Sport? {
        let q = name.trimmingCharacters(in: .whitespaces)
        return all.first { $0.name.caseInsensitiveCompare(q) == .orderedSame }
    }

    /// Catalogue filtered by a search query (empty → the whole list). Names only, case-insensitive.
    static func matching(_ query: String) -> [Sport] {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return all }
        return all.filter { $0.name.range(of: q, options: .caseInsensitive) != nil }
    }

    /// Sports where a step count is meaningful , feet on the ground , so the workout summary can show
    /// steps (#398). Deliberately narrow: outdoor + treadmill run/walk and hiking, NOT cycling/rowing/
    /// swimming (no footfalls) or gym/court sports (a step tally would be noise). Kept in lockstep with
    /// the Android `WorkoutCatalog.ON_FOOT_SPORTS`.
    static let onFootSportNames: Set<String> = [
        "Running", "Walking", "Hiking", "Treadmill run", "Treadmill walk",
    ]

    /// Whether `sportName` (a catalogue name, possibly free-typed) is an on-foot sport that should show a
    /// step count. Case-insensitive, whitespace-trimmed.
    static func isOnFoot(_ sportName: String) -> Bool {
        let q = sportName.trimmingCharacters(in: .whitespaces)
        return onFootSportNames.contains { $0.caseInsensitiveCompare(q) == .orderedSame }
    }

    /// Sports with no footfalls at all, whose strokes and pedalling the strap's motion counter takes for
    /// steps. Narrower than "not on foot" on purpose: gym and court sports have real strides between their
    /// other movements. Kept in lockstep with Android `WorkoutSport.NO_FOOTFALL_SPORTS`.
    static let noFootfallSportNames: Set<String> = [
        "Pool swim", "Open-water swim", "Cycling", "Indoor cycle", "Mountain biking", "Spinning",
        "Rowing", "Row machine", "Kayaking", "Stand-up paddleboard", "Surfing", "Sailing", "Wheelchair",
        // Names Apple Health, Health Connect, activity files, gym machines and WHOOP exports bring
        // for the same movements. A triathlon ("Swim Bike Run") holds a run and keeps its steps.
        "Swimming", "Paddling", "Hand cycling", "Wheelchair walk", "Wheelchair run", "Underwater diving",
        "Scuba diving", "Diving", "Biking", "Indoor Bike", "Rower", "Spin", "Assault bike",
        "Paddleboarding", "Canoeing",
    ]

    /// Whether `sportName` (a catalogue name, possibly free-typed) is a sport without footfalls.
    /// Case-insensitive, whitespace-trimmed.
    static func isNoFootfall(_ sportName: String) -> Bool {
        let q = sportName.trimmingCharacters(in: .whitespaces)
        return noFootfallSportNames.contains { $0.caseInsensitiveCompare(q) == .orderedSame }
    }

    // MARK: - What the phone's health store is told about where a session happened (#2928)

    /// Where a swim took place, for the health store's own swimming field.
    enum SwimWater: String, Codable, Sendable { case pool, openWater }

    /// The location facts one session carries into Apple Health.
    struct HealthLocation: Equatable, Sendable {
        let environment: Environment
        let swim: SwimWater?

        /// The indoor flag, or nil when the sport genuinely says nothing about it. nil writes NO flag
        /// rather than a guess: a reader treats a missing flag as unknown, where `false` asserts outdoors.
        var isIndoor: Bool? { environment == .either ? nil : environment == .indoor }
    }

    /// What to tell the health store about one session's location.
    ///
    /// A workout written with only an activity type leaves the location unknown, and a reader then falls
    /// back to outdoors for running, walking and cycling: a treadmill run exported from here showed up in
    /// Strava as an outdoor run, and a pool swim was indistinguishable from open water. The catalogue
    /// already knows each sport's environment, so the answer comes from there; `either` is resolved by
    /// whether the session actually recorded a route, rather than pretending every sport without GPS is
    /// indoors. (Refs #2928)
    static func healthLocation(sportNamed name: String, hasRoute: Bool) -> HealthLocation {
        let declared = sport(named: name)?.environment ?? .either
        let environment: Environment = (declared == .either && hasRoute) ? .outdoor : declared
        return HealthLocation(environment: environment, swim: swimWater(sportNamed: name))
    }

    /// Pool or open water, for a sport that is a swim at all; nil for anything else and for a swim whose
    /// name does not say (the store then carries no swimming location rather than a guess).
    static func swimWater(sportNamed name: String) -> SwimWater? {
        let n = name.lowercased()
        guard n.contains("swim") else { return nil }
        if n.contains("pool") { return .pool }
        if n.contains("open") { return .openWater }   // "Open-water swim", "open water swimming"
        return nil
    }
}
