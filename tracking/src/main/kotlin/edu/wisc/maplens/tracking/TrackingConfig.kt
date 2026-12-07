package edu.wisc.maplens.tracking

/**
 * Every tunable threshold in one place. Defaults are the proposal values;
 * pilot tuning changes them here, nowhere else.
 */
data class TrackingConfig(
    /** Requested 50 Hz for walking traces; Android may deliver a different rate. */
    val recordingPeriodUs: Int = 20_000,
    /** Live diagnostics refresh independently of the sensor sampling rate. */
    val recordingUiPeriodMs: Long = 100,
    /** Heading low-pass time constant: steadies hand jitter without lagging a real turn. */
    val headingSmoothingSeconds: Double = 0.08,
    /**
     * Minimum length of the floor-projected facing vector (unitless, 0 to √2). Below it, or with
     * the screen facing down past this much, the heading is reported as unavailable.
     */
    val headingMinProjection: Double = 0.25,
    /** A heading older than this is too stale to align to or to attach to a step. */
    val headingFreshnessNs: Long = 500_000_000,
    /** How far back a delayed step-detector event can look up its footfall heading. */
    val headingHistoryNs: Long = 3_000_000_000,
    /** Accelerometer-peak steps (experimental): slow baseline that tracks gravity. */
    val peakGravitySeconds: Double = 0.8,
    /** Fast smoothing of |a| − gravity; short enough to keep each heel-strike bump. */
    val peakSmoothingSeconds: Double = 0.04,
    /** Peak height, m/s² above baseline, that counts as a step. */
    val peakThreshold: Double = 0.75,
    /** The signal must dip below this (m/s²) before the next peak can count (hysteresis). */
    val peakRearmThreshold: Double = -0.15,
    /** Fused step sources: footfalls closer than this are one footfall seen twice. */
    val stepFuseGapNs: Long = 300_000_000,
    /**
     * ...and footfalls closer than this share of the recent step interval are the second
     * accelerometer peak of one stride (heel strike, then push-off about half a step later).
     */
    val stepFuseCadenceShare: Double = 0.55,
    /**
     * Accelerometer peaks fill in only after the detector has been quiet this long: about two
     * missed steps at a normal pace, so they never double a working detector.
     */
    val stepFuseQuietNs: Long = 1_200_000_000,
    /** At most one step per 0.3 s, i.e. about 3.3 steps/s, above a brisk walk. */
    val peakMinIntervalNs: Long = 300_000_000,
    /** A sample gap longer than this restarts the peak filters instead of bridging it. */
    val peakMaxGapNs: Long = 500_000_000,
    /**
     * Walking gate ([WalkingGate]): a detected step only moves the user if it looks like
     * walking. Thresholds from four EH3 walks (phone held in front, 339 steps), where walking
     * stayed within: gyro RMS ≤ 1.45 rad/s, vertical RMS ≥ 1.0 m/s², vertical/horizontal
     * ≥ 0.71, horizontal RMS ≤ 2.4 m/s². Each bound leaves a margin outside that range.
     */
    val gaitGateEnabled: Boolean = true,
    /** Sensor window before each footfall that the checks look at. */
    val gaitWindowNs: Long = 800_000_000,
    /** Turning faster than this (RMS over the window) is waving or shaking, not walking. */
    val gaitMaxGyroRms: Double = 2.0,
    /** Walking bobs the phone up and down; less vertical motion than this is not a step. */
    val gaitMinVerticalRms: Double = 0.28,
    /** Violent up/down motion can look vertical even when the user is standing still. */
    val gaitMaxVerticalRms: Double = 4.0,
    /** Vertical over horizontal motion: walking is mostly vertical, shaking mostly not. */
    val gaitMinVerticalShare: Double = 0.55,
    /** More side-to-side acceleration than this (RMS, m/s²) is shaking. */
    val gaitMaxHorizontalRms: Double = 4.0,
    /** Gentle hand-held gait can have less vertical motion when spin and sway are modest. */
    val gaitQuietMaxGyroRms: Double = 1.4,
    val gaitQuietMaxHorizontalRms: Double = 2.0,
    val gaitQuietMinVerticalShare: Double = 0.40,
    /** Minimum interval between accepted footfalls. */
    val gaitMinIntervalNs: Long = 300_000_000,
    /** Maximum age of attitude and motion evidence at the corresponding sample or footfall. */
    val gaitFreshnessNs: Long = 120_000_000,
    /** Causal vertical smoothing and hysteresis for identifying a rise and fall. */
    val gaitVerticalSmoothingSeconds: Double = 0.04,
    val gaitVerticalExcursion: Double = 0.35,
    /** Use smaller signed excursions for light footfalls below the normal bob level. */
    val gaitLightVerticalRms: Double = 0.6,
    val gaitLightVerticalExcursion: Double = 0.15,
    /** Reject many rapid reversals within the footfall window. */
    val gaitMaxVerticalReversals: Int = 6,
    /**
     * Standing still: vertical RMS below this over [gaitStillWindowNs]. Walking stays above
     * 1.0 m/s² (EH3 walks) and a held, still phone well below 0.1, so the display can stop the
     * user within half a second of them stopping.
     */
    val gaitStillVerticalRms: Double = 0.25,
    val gaitStillWindowNs: Long = 450_000_000,
    /**
     * A walk starts after this many footfalls, each within [gaitRhythmStartGapNs] of the
     * one before. Swinging a phone held in place passes single footfall checks now and then,
     * 2-7 s apart, but not three in a row; walkers step every 0.4-0.8 s.
     */
    val gaitRhythmFootfalls: Int = 3,
    val gaitRhythmStartGapNs: Long = 1_300_000_000,
    /** A walk lasts while each footfall comes within this long of the last one passed. */
    val gaitRhythmKeepGapNs: Long = 1_500_000_000,
    /**
     * A walk that paused less than [gaitResumeWindowNs] ago (a corner, a door) restarts after
     * this many footfalls instead of [gaitRhythmFootfalls]: the walker was just walking.
     */
    val gaitResumeFootfalls: Int = 2,
    val gaitResumeWindowNs: Long = 5_000_000_000,
    /**
     * During a walk, a footfall that only fails [gaitMaxGyroRms] still counts: walking round a
     * corner turns the phone. Field test, Nov 12: those footfalls were dropped, the walk broke,
     * and the dot waited three fresh footfalls (about 2 s) after every turn. Turning on the
     * spot doesn't bob, so the other checks still stop it.
     */
    val gaitTurnWhileWalking: Boolean = true,
    val particleCount: Int = 300,
    /** Per-particle step-length noise, as a fraction of k. */
    val stepLengthNoise: Double = 0.10,
    /** Spread of each particle's own k around the calibrated k at start, as a fraction. */
    val initialStepLengthSpread: Double = 0.15,
    /** Learn k on the legs out of START ([StepLengthCalibrator], #12) and re-draw particle k. */
    val autoCalibrateStepLength: Boolean = true,
    /** Calibrate at the first turn at least this many steps from START; ±1 step is then ≤ 7%. */
    val calibrationMinSteps: Int = 15,
    /** A step this far off the leg's corridor may be a turn (half of a right angle). */
    val calibrationTurnDeg: Double = 45.0,
    /** Consecutive off-corridor steps that confirm a turn, so one wobble isn't one. */
    val calibrationTurnConfirmSteps: Int = 2,
    /**
     * Largest change from the starting k accepted, as a fraction; also how closely a turn node
     * must match the step count at the starting k when the corridor has several...
     */
    val calibrationMaxChange: Double = 0.5,
    /** ...or within this many steps, whichever is larger (short legs). */
    val calibrationStepSlack: Double = 3.0,
    /** Spread of each particle's k around the calibrated k once it is known, as a fraction. */
    val calibratedStepLengthSpread: Double = 0.10,
    /**
     * Share of the cloud re-placed just past the calibration turn; the rest keeps its place and
     * weight, so a turn put on the wrong branch is not a silent snap.
     */
    val calibrationReplaceFraction: Double = 0.5,
    /** Weight of a kept particle against a re-placed one right after calibration. */
    val calibrationKeptWeight: Double = 0.1,
    /**
     * Corner recovery ([ParticleTracker]): a step this far off both ways along the particle's
     * corridor means it overshot a junction the user turned at...
     */
    val cornerMisfitDeg: Double = 60.0,
    /** ...so if a junction within this many steps has an exit within this of the heading... */
    val cornerBacktrackSteps: Double = 2.0,
    /** ...the particle moves back onto that exit. */
    val cornerExitMaxDeg: Double = 45.0,
    /** σθ in the heading weight exp(−(θ − β)² / 2σθ²), and for branch choice at junctions. */
    val headingSigmaDeg: Double = 20.0,
    /** Resample when the effective particle count drops below this fraction of N. */
    val resampleFraction: Double = 0.5,
    /** Weight multiplier for a particle that tries to walk past a dead end ("~0"). */
    val deadEndWeight: Double = 1e-3,
    /** Particles within this distance are one cluster; the estimate is the heaviest cluster. */
    val clusterRadiusMeters: Double = 2.0,
    /** LOW if particle spread exceeds this (about one door gap). */
    val maxSpreadMeters: Double = 3.0,
    /** LOW if the top cluster holds less than this share of weight. */
    val minTopClusterWeight: Double = 0.60,
    /** LOW if heading is this far off every corridor for [headingWindowSteps]. */
    val maxHeadingErrorDeg: Double = 30.0,
    val headingWindowSteps: Int = 10,
    /**
     * Within this many steps of a node, every corridor at the node counts for the heading fit,
     * so the step right after a corner isn't a misfit.
     */
    val nodeSnapSteps: Double = 1.0,
    /** Turn fit: a heading change of more than this within [turnWindowSteps] is a turn... */
    val turnMinDeg: Double = 45.0,
    val turnWindowSteps: Int = 3,
    /** Steps the new heading must hold before it counts as a turn; one wobble isn't one. */
    val turnConfirmSteps: Int = 2,
    /**
     * ...that fits if a corridor leaving a node within max(2σ, [turnSearchSteps] · k) of the
     * estimate, or the estimate's own corridor, is within this of the new heading.
     */
    val turnBranchMaxDeg: Double = 45.0,
    val turnSearchSteps: Double = 5.0,
    /** Minimum steps between scan prompts. */
    val scanCooldownSteps: Int = 20,
    /** Sign accepted only within max(sigmaMultiplier * sigma, minMeters) of the cloud. */
    val scanAcceptSigmaMultiplier: Double = 3.0,
    val scanAcceptMinMeters: Double = 5.0,
    /** Weight kept on the old k when refining at a landmark. */
    val landmarkBlendOld: Double = 0.7,
    /**
     * A sign counts as "where the cloud already is" when this share of the cloud's weight is
     * near its door. Below that the sign is rejected ([signRelocates] false, the A5 gate) or
     * moves the whole cloud to the door ([signRelocates] true).
     */
    val signGateMinWeight: Double = 0.05,
    /**
     * A room number the walker stands at and points the camera at is better evidence than a
     * drifted dead-reckoning cloud, so by default a readable sign always re-anchors, moving the
     * cloud if it was elsewhere (never silently: the result says so). Field tests on EH3 had
     * correct nearby signs rejected as "too far" once the cloud had drifted. False restores
     * the A5 distance gate for evaluation runs.
     */
    val signRelocates: Boolean = true,
    /** Door signs hang about this far from the corridor centreline (half a 2 m corridor). */
    val signWallOffsetMeters: Double = 1.0,
    /**
     * Turn θ0 by the heading a sign scan measures. Off: the fix comes from where the walker is
     * assumed to stand (1 m wall offset, distance from text height), and a 0.3 m error there
     * turns it by 10-20° when standing close to the sign. Field tests on EH3 (Dec 2026) left
     * walkers facing slightly off after an otherwise correct scan, while θ0 from START plus
     * the turn anchors was already right. The position re-anchor is unchanged.
     */
    val signFixesHeading: Boolean = false,
    /** A sign heading fix larger than this is distrusted (wrong side, misread) and skipped. */
    val signHeadingMaxFixDeg: Double = 100.0,
    /** σ of the Gaussian the cloud is re-weighted with around a sign anchor... */
    val signAnchorSigmaMeters: Double = 1.5,
    /** ...widened to this share of the read distance (a distance read off text is rough). */
    val signDistanceSigmaShare: Double = 0.35,
    /** Share of the cloud re-placed around an accepted sign anchor. */
    val signReinjectFraction: Double = 0.3,
    /** Distances read off a sign beyond this are clamped: text that small is unreliable. */
    val signMaxReadMeters: Double = 8.0,
    /**
     * Height of the room-number characters on the building's door signs, for reading a
     * distance off how tall they look. A guess for EH3 plaques; measure on the evaluation walks.
     */
    val signTextHeightMeters: Double = 0.04,
    /** Refine k at every landmark (accepted sign, turn at a junction) after START. */
    val landmarkStepLength: Boolean = true,
    /** Turn anchors: a heading this far off the current leg... */
    val turnAnchorMinDeg: Double = 60.0,
    /** ...for this many steps in a row is a turn... */
    val turnAnchorConfirmSteps: Int = 2,
    /** ...made at a junction within this many steps (plus the confirming ones) behind. */
    val turnAnchorNodeSteps: Double = 2.5,
    /** Refine k between two landmarks only over at least this many steps... */
    val legMinSteps: Int = 8,
    /** ...and only if the measured k is within this share of the current one. */
    val legMaxChange: Double = 0.3,
    /** Display-only stride used to turn steps into meters. */
    val nominalStrideMeters: Double = 0.7,
    /** Scan-to-orient (ADR 0006): bearing noise per observation kind. */
    val orientDoorSigmaDeg: Double = 10.0,
    /** Room signs sit this far off the corridor centre, as a share of typical door spacing. */
    val orientDoorSideFraction: Double = 0.3,
    val orientAxisSigmaDeg: Double = 5.0,
    val orientOpeningSigmaDeg: Double = 20.0,
    /** Likelihood floor so one misread or misdetection can't veto the true offset. */
    val orientOutlierFloor: Double = 0.05,
    /** Candidate offsets closer than this are one peak. */
    val orientPeakSeparationDeg: Double = 20.0,
    /** Auto-apply only if the best peak beats the runner-up by this log-likelihood (~10x). */
    val orientClearMargin: Double = 2.3,
    /** A photo reading this many room numbers is a posted map; facing it means map up. */
    val orientPosterMinLabels: Int = 3,
    val orientPosterSigmaDeg: Double = 10.0,
    /** Guided scan: photos per turn, evenly spaced, and the gates each photo must pass. */
    val orientScanPhotos: Int = 8,
    val orientCaptureYawToleranceDeg: Double = 4.0,
    val orientCaptureMaxPitchDeg: Double = 20.0,
    val orientCaptureMaxRollDeg: Double = 8.0,
    /** "Steady": yaw moved less than this over [orientCaptureSteadyMs]. */
    val orientCaptureSteadyDeg: Double = 1.5,
    val orientCaptureSteadyMs: Long = 400,
    /** Vanishing points: edges weaker than this share of the strongest don't vote. */
    val orientVpEdgeFraction: Double = 0.15,
    /** Edges this close to vertical (door frames) or to the horizon carry no depth. */
    val orientVpSkipVerticalDeg: Double = 15.0,
    val orientVpSkipHorizontalDeg: Double = 4.0,
    val orientVpPeakHalfWidthDeg: Int = 3,
    /** Neighbourhood radius (px) for edge direction, and how line-like (0–1) a voter must be. */
    val orientVpTensorRadius: Int = 2,
    val orientVpMinCoherence: Double = 0.7,
    /** A peak needs this share of all votes to count as a corridor direction. */
    val orientVpMinStrength: Double = 0.2,
    /** "Looking down the corridor" only if the point is inside this share of the view. */
    val orientVpInViewFraction: Double = 0.8,
)
