// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util

import android.content.Context
import android.provider.Settings

/**
 * GX-m10: the system reduce-motion setting, read from
 * `Settings.Global.ANIMATOR_DURATION_SCALE`. The scale is 0 when the user
 * (or the accessibility "Remove animations" toggle) turns animations off;
 * 1 is the default. Anything else is a slowdown/speed-up factor, not a
 * reduce-motion request, so only exactly 0 counts.
 */
fun reduceMotionFromAnimatorScale(scale: Float): Boolean = scale == 0f

/**
 * GX-m10: reads the live setting. Any failure (no resolver, unreadable
 * setting) degrades to "motion on" — decorative motion is the default,
 * never something a read error can silently disable.
 */
fun Context.isReduceMotionEnabled(): Boolean =
    runCatching {
        reduceMotionFromAnimatorScale(
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f),
        )
    }.getOrDefault(false)
