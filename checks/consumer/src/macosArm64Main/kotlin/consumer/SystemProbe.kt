@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import io.github.hshevin.marki.*
import platform.AppKit.NSApplication
import platform.Foundation.*
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject
import platform.posix.fflush

private class HostDelegate : NSObject(), UNUserNotificationCenterDelegateProtocol

fun macMain(args: Array<String>) {
    if ("--transfer-probe" in args) return transferProbe()
    if ("--system-probe" !in args) return main(args)
    val manual = "--notify" in args
    var finished = false
    systemNotifications { id ->
        check(NSThread.isMainThread && id == "transfer")
        println("Clicked $id")
        finished = true
    }.use { notices ->
        check(notices.availability == NotificationAvailability.AVAILABLE)
        systemNotifications { error("Unexpected click") }.use {
            check(it.availability == NotificationAvailability.DELEGATE_BUSY)
        }
        check(notices.availability == NotificationAvailability.AVAILABLE)
        if (manual) NSApplication.sharedApplication.finishLaunching()
        notices.authorization { status ->
            check(NSThread.isMainThread)
            println("Authorization $status")
            check(status != NotificationAuthorization.FAILED && status != NotificationAuthorization.UNAVAILABLE)
            if (!manual) finished = true
            else notices.requestAuthorization { answer ->
                println("Requested $answer")
                notices.send(SystemNotification("transfer", "MarkI", "Click to finish", sound = true)) {
                    println("Send $it")
                    if (answer == NotificationAuthorization.DENIED) {
                        check(it == NotificationResult.DENIED)
                        finished = true
                    } else check(it == NotificationResult.SUBMITTED)
                }
            }
        }
        val limit = NSDate.dateWithTimeIntervalSinceNow(if (manual) 90.0 else 10.0)
        while (!finished && limit.timeIntervalSinceNow > 0)
            NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.05))
        check(finished)
    }
    val center = UNUserNotificationCenter.currentNotificationCenter()
    val host = HostDelegate()
    systemNotifications { }.use {
        check(it.availability == NotificationAvailability.AVAILABLE)
        center.delegate = host
        check(it.availability == NotificationAvailability.DELEGATE_BUSY)
    }
    check(center.delegate === host)
    center.delegate = null
    check(revealFiles(emptyList()) == FileActionResult.INVALID_PATH)
    check(openFile("relative") == FileActionResult.INVALID_PATH)
    if (!manual) {
        beginActivity("MarkI transfer probe").use {
            check(it.active)
            println("Active")
            fflush(null)
            check(readln() == "close")
        }
        println("Released")
        fflush(null)
        check(readln() == "exit")
    }
}
