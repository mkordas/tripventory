import Foundation
import ActivityKit
import SwiftUI
import WidgetKit

@available(iOS 16.2, *)
struct PulseAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        let title: String
        let detail: String
    }
    let id: String
}

#if PULSE_WIDGET
@main
struct PulseWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: PulseAttributes.self) { context in
            HStack(spacing: 16) {
                Image(systemName: "airplane").accessibilityHidden(true)
                VStack(alignment: .leading) {
                    Text(context.state.title).font(.headline)
                    if !context.isStale { Text(context.state.detail).monospacedDigit() }
                }
            }.padding().privacySensitive().widgetURL(URL(string: "tripventory-pulse://open"))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) { Image(systemName: "airplane") }
                DynamicIslandExpandedRegion(.center) { Text(context.state.title).privacySensitive() }
                DynamicIslandExpandedRegion(.bottom) {
                    if !context.isStale { Text(context.state.detail).monospacedDigit().privacySensitive() }
                }
            } compactLeading: {
                Image(systemName: "airplane")
            } compactTrailing: {
                Text(context.isStale ? "…" : context.state.title).privacySensitive()
            } minimal: {
                Image(systemName: "airplane")
            }.widgetURL(URL(string: "tripventory-pulse://open"))
        }
    }
}
#else
import UserNotifications
import ComposeApp

struct PulsePlan: Decodable {
    let id: String
    let title: String
    let detail: String
    let departure: Double
    let end: Double
    let expires: Double
    let active: Bool
    let reminders: [Int]
}

@MainActor
enum PulseCards {
    private static var generation = 0

    static func apply(_ value: String) {
        guard let plans = try? JSONDecoder().decode([PulsePlan].self, from: Data(value.utf8)) else { return }
        generation += 1
        let current = generation
        let center = UNUserNotificationCenter.current()
        Task {
            let pending = await center.pendingNotificationRequests()
            guard current == generation else { return }
            center.removePendingNotificationRequests(withIdentifiers: pending.map(\.identifier).filter { $0.hasPrefix("pulse.") })
            let now = Date().timeIntervalSince1970 * 1000
            for plan in plans {
                for hours in plan.reminders {
                    let delay = (plan.departure - now) / 1000 - Double(hours * 3600)
                    guard delay > 0 else { continue }
                    let message = UNMutableNotificationContent()
                    message.title = plan.title
                    message.body = plan.detail
                    message.userInfo = ["pulseLocal": plan.id, "expiry": plan.departure]
                    let trigger = UNTimeIntervalNotificationTrigger(timeInterval: delay, repeats: false)
                    guard current == generation else { return }
                    center.add(UNNotificationRequest(identifier: "pulse.\(plan.id).\(hours)", content: message, trigger: trigger),
                               withCompletionHandler: nil)
                }
            }
            if #available(iOS 16.2, *) {
                let plan = plans.first { $0.active && $0.departure - now <= 21600000 && $0.end > now }
                let activities = Activity<PulseAttributes>.activities
                for item in activities where item.attributes.id != plan?.id {
                    await item.end(nil, dismissalPolicy: .immediate)
                }
                guard current == generation, let plan, ActivityAuthorizationInfo().areActivitiesEnabled else { return }
                let state = PulseAttributes.ContentState(title: plan.title, detail: plan.detail)
                let content = ActivityContent(state: state, staleDate: Date(timeIntervalSince1970: min(plan.expires, plan.end)/1000))
                if let item = activities.first(where: { $0.attributes.id == plan.id }) {
                    await item.update(content)
                } else {
                    _ = try? Activity.request(attributes: PulseAttributes(id: plan.id), content: content, pushType: nil)
                }
            }
        }
    }

    static func open() {
        if #available(iOS 16.2, *), let id = Activity<PulseAttributes>.activities.first?.attributes.id {
            FlightPulseDevice.shared.open(id: id)
        }
    }
}
#endif
