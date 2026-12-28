//! Pure service-reminder decision shared by iOS `ServiceReminderMonitor` and Android
//! `ServiceReminderMonitor`. Storage, notification permission and timer ownership stay in
//! the host apps.

const REMINDER_COOLDOWN_MS: i64 = 7 * 86_400_000;

/// True when a reading is at or below the enabled threshold and the previous reminder is at
/// least one week old (or absent). Non-finite and non-positive inputs never remind.
pub fn should_remind(
    remaining_km: f64,
    threshold_km: f64,
    last_notified_at_ms: Option<i64>,
    enabled: bool,
    at_ms: i64,
) -> bool {
    if !enabled
        || !remaining_km.is_finite()
        || !threshold_km.is_finite()
        || threshold_km <= 0.0
        || remaining_km > threshold_km
    {
        return false;
    }
    match last_notified_at_ms {
        None => true,
        Some(last) => at_ms.saturating_sub(last) >= REMINDER_COOLDOWN_MS,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cooldown_uses_inclusive_seven_day_boundary() {
        let at = 1_700_000_000_000;
        let just_inside = at - (REMINDER_COOLDOWN_MS - 1);
        let exactly = at - REMINDER_COOLDOWN_MS;
        assert!(!should_remind(800.0, 1000.0, Some(just_inside), true, at));
        assert!(should_remind(800.0, 1000.0, Some(exactly), true, at));
    }

    #[test]
    fn invalid_thresholds_and_distances_never_remind() {
        assert!(!should_remind(f64::NAN, 1000.0, None, true, 0));
        assert!(!should_remind(800.0, 0.0, None, true, 0));
        assert!(!should_remind(800.0, f64::INFINITY, None, true, 0));
        assert!(should_remind(-1.0, 1000.0, None, true, 0));
    }
}
