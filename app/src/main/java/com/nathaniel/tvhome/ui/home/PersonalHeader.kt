package com.nathaniel.tvhome.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nathaniel.tvhome.prefs.WeatherLocation
import com.nathaniel.tvhome.ui.theme.Scenic
import com.nathaniel.tvhome.weather.WeatherState
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

const val OWNER_NAME = "Nathaniel Lucky Smith"

/** Time-of-day greeting, like "Good Evening". */
fun greetingFor(now: LocalDateTime): String = when (now.hour) {
    in 5..11 -> "Good Morning"
    in 12..16 -> "Good Afternoon"
    else -> "Good Evening"
}

/** Greeting during the Christmas season, replacing the time-of-day greeting. */
fun festiveGreeting(date: LocalDate): String =
    if (date.monthValue == 12 && date.dayOfMonth in 24..25) "Merry Christmas" else "Season's greetings"

/** The gold line under the date: a countdown, then the big days by name. Null outside 1–25 December. */
fun christmasCountdown(date: LocalDate): String? {
    if (date.monthValue != 12 || date.dayOfMonth !in 1..25) return null
    return when (val days = 25 - date.dayOfMonth) {
        0 -> "Christmas Day"
        1 -> "Christmas Eve"
        2 -> "Tomorrow's Christmas Eve"
        else -> "$days days to Christmas" // always 3 or more here, so never "1 days"
    }
}

/** Last day the holly faded in, so the gentle entrance plays once a day rather than every visit. */
private var hollyShownOn: LocalDate? = null

/** Ticks once per second (or per minute), aligned to the wall clock. */
@Composable
fun rememberNow(withSeconds: Boolean): LocalDateTime {
    val now by produceState(LocalDateTime.now(), withSeconds) {
        while (true) {
            val current = LocalDateTime.now()
            value = current
            val waitMs = if (withSeconds) 1000L - current.nano / 1_000_000 else (60 - current.second) * 1000L - current.nano / 1_000_000
            delay(waitMs.coerceAtLeast(50))
        }
    }
    return now
}

@Composable
fun PersonalHeader(
    use24Hour: Boolean,
    showSeconds: Boolean,
    weather: WeatherState,
    location: WeatherLocation,
    modifier: Modifier = Modifier,
    festive: Boolean = false,
) {
    val now = rememberNow(showSeconds)
    val locale = Locale.getDefault()
    val timePattern = when {
        use24Hour && showSeconds -> "HH:mm:ss"
        use24Hour -> "HH:mm"
        showSeconds -> "h:mm:ss"
        else -> "h:mm"
    }
    val today = now.toLocalDate()
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (festive) {
                FestiveHolly(today)
                Spacer(Modifier.width(8.dp))
            }
            Row {
            Text(
                if (festive) festiveGreeting(today) else greetingFor(now),
                style = Scenic.Welcome.copy(fontSize = 27.sp).let { if (festive) it.copy(color = FestiveGold, shadow = SoftTextShadow) else it },
                modifier = Modifier.alignByBaseline(),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                OWNER_NAME,
                style = Scenic.Name.copy(
                    fontSize = 30.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.96f),
                    shadow = androidx.compose.ui.graphics.Shadow(
                        androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.22f),
                        androidx.compose.ui.geometry.Offset(0f, 1f),
                        5f,
                    ),
                ),
                modifier = Modifier.alignByBaseline().offset(y = 4.dp),
            )
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.trimVertical(top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(now.format(DateTimeFormatter.ofPattern(timePattern, locale)), style = Scenic.Clock)
            if (!use24Hour) {
                Spacer(Modifier.width(6.dp))
                Text(
                    now.format(DateTimeFormatter.ofPattern("a", locale)),
                    style = Scenic.Date.copy(fontSize = 34.sp, fontWeight = FontWeight.SemiBold),
                )
            }
            Spacer(Modifier.width(18.dp))
            Box(Modifier.width(1.dp).height(28.dp).background(Scenic.TextPrimary.copy(alpha = 0.35f)))
            Spacer(Modifier.width(18.dp))
            Column {
                Text(
                    now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", locale)),
                    style = Scenic.Date.copy(fontSize = 26.sp, color = Scenic.TextPrimary.copy(alpha = 0.94f)),
                )
                val countdown = if (festive) christmasCountdown(today) else null
                if (countdown != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(countdown, style = Scenic.Date.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = FestiveGold, shadow = SoftTextShadow))
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        WeatherWidget(weather, location)
    }
}

/** Bright, saturated gold: keeps its colour on camera and in a lit room, where pale cream washes out to white. */
private val FestiveGold = androidx.compose.ui.graphics.Color(0xFFFFC93C)

private val SoftTextShadow = androidx.compose.ui.graphics.Shadow(
    androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.8f),
    androidx.compose.ui.geometry.Offset(0f, 1.5f),
    5f,
)

/** The same holly as on Now Playing, sized to the greeting's capitals; fades in softly once a day. */
@Composable
private fun FestiveHolly(today: LocalDate) {
    val motion = rememberFestiveMotion()
    val firstToday = hollyShownOn != today
    val alpha = remember { Animatable(if (firstToday && motion) 0f else 1f) }
    LaunchedEffect(today) {
        hollyShownOn = today
        if (alpha.value < 1f) alpha.animateTo(1f, tween(1_200, delayMillis = 300, easing = FastOutSlowInEasing))
    }
    HollySprig(Modifier.size(32.dp).graphicsLayer { this.alpha = alpha.value })
}

/** Removes the empty space a large font reserves above and below its digits, so lines sit tightly. */
private fun Modifier.trimVertical(top: Dp, bottom: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val t = top.roundToPx()
    val b = bottom.roundToPx()
    val height = (placeable.height - t - b).coerceAtLeast(0)
    layout(placeable.width, height) { placeable.place(0, -t) }
}
