package computer.nirvana.moksha.settings

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.util.function.Consumer

/** Navigation owns the selected route. A tab click only requests a change. */
class TabBar(context: Context, private val navigate: Consumer<Nav.Tab>) {
    private data class Badge(val count: Int, val meaning: String)
    private val badges = mutableStateMapOf<Nav.Tab, Badge>()
    private var active by mutableStateOf<Nav.Tab?>(null)
    private val typeface = FontFamily(Brand.manrope(context, 600))

    @JvmField val view = ComposeView(context).apply { setContent { Tabs() } }

    fun select(tab: Nav.Tab) { active = tab }

    fun badge(tab: Nav.Tab, count: Int, meaning: String?) {
        if (count > 0) badges[tab] = Badge(count, meaning ?: "new") else badges.remove(tab)
    }

    @Composable
    private fun Tabs() {
        val hairline = with(LocalDensity.current) { Brand.hairline(view.context).toDp() }
        Column(Modifier.background(Color(Brand.TAB_BAR))) {
            Spacer(Modifier.fillMaxWidth().height(hairline).background(Color(Brand.LINE)))
            Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 4.dp, vertical = 6.dp)) {
                for (tab in Nav.Tab.entries) {
                    val selected = active == tab
                    val badge = badges[tab]
                    val description = "${tab.label}, tab, ${tab.ordinal + 1} of ${Nav.Tab.entries.size}" +
                        (badge?.let { ", ${it.count} ${it.meaning}" } ?: "")
                    Column(
                        Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp))
                            .selectable(selected, role = Role.Tab) { navigate.accept(tab) }
                            .semantics {
                                contentDescription = description
                                if (selected) {
                                    stateDescription = "Selected"
                                    // Android omits the standard click action on the active tab.
                                    customActions = listOf(CustomAccessibilityAction("Return to ${tab.label} home") {
                                        navigate.accept(tab)
                                        true
                                    })
                                }
                            },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        TabContent(tab, selected, badge)
                    }
                }
            }
        }
    }

    @Composable
    private fun TabContent(tab: Nav.Tab, selected: Boolean, badge: Badge?) {
        val tint = Color(if (selected) Brand.ACCENT else Brand.MUTED)
        Box(Modifier.size(64.dp, 32.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            val pill = Modifier.size(56.dp, 30.dp)
            Box(if (selected) pill.background(Color(Brand.ACCENT_TINT), CircleShape) else pill,
                contentAlignment = Alignment.Center) {
                Image(painterResource(tab.icon), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(tint))
            }
            if (badge != null) {
                Box(Modifier.align(Alignment.TopEnd).sizeIn(minWidth = 18.dp, minHeight = 18.dp)
                    .background(Color(Brand.BRICK), CircleShape).padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center) {
                    BasicText(if (badge.count > 99) "99+" else badge.count.toString(),
                        style = TextStyle(Color(Brand.ON_DANGER), 11.sp, fontFamily = typeface), maxLines = 1)
                }
            }
        }
        // Five labels share a row. Accessibility always exposes the full name.
        val size = with(LocalDensity.current) { (11.dp * fontScale.coerceAtMost(1.3f)).toSp() }
        BasicText(tab.label, Modifier.padding(top = 2.dp).clearAndSetSemantics {},
            style = TextStyle(tint, size, fontFamily = typeface, letterSpacing = 0.01.em),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
