package dev.arc.launcher.robo

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.core.os.bundleOf
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.NotificationHub
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 33, 36])
class NotificationHubTest {

    @After
    fun reset() = NotificationHub.clear()

    @Suppress("DEPRECATION")
    private fun sbn(pkg: String, id: Int, flags: Int = 0, time: Long = id.toLong(), title: String = "t$id"): StatusBarNotification {
        val n = Notification.Builder(ApplicationProvider.getApplicationContext(), "c")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText("body $id")
            .build()
        n.flags = n.flags or flags
        n.extras.putAll(bundleOf(Notification.EXTRA_TITLE to title))
        return StatusBarNotification(pkg, pkg, id, null, 0, 0, 0, n, Process.myUserHandle(), time)
    }

    @Test
    fun countsOnlyClearableUserNotifications() {
        NotificationHub.publish(
            arrayOf(
                sbn("chat", 1),
                sbn("chat", 2),
                sbn("music", 3, Notification.FLAG_ONGOING_EVENT),
                sbn("mail", 4, Notification.FLAG_NO_CLEAR),
                sbn("mail", 5, Notification.FLAG_GROUP_SUMMARY),
                sbn("dev.arc.launcher", 6),
            ),
            ownPackage = "dev.arc.launcher",
        )
        val user = Process.myUserHandle()
        assertEquals(mapOf(NotificationHub.badgeKey("chat", user) to 2), NotificationHub.counts.value)
        assertEquals(listOf("t2", "t1"), NotificationHub.feed.value.map { it.title })
    }

    @Test
    fun feedKeepsLatestTwenty() {
        NotificationHub.publish(Array(30) { sbn("p$it", it, time = it.toLong()) }, ownPackage = "x")
        val feed = NotificationHub.feed.value
        assertEquals(20, feed.size)
        assertEquals(29L, feed.first().postTime)
    }
}
