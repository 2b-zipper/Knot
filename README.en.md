# Knot - Xposed module for LINE

[日本語](README.md) | **English** | [繁體中文](README.zh-Hant.md)

<p>
  <a href="https://github.com/2b-zipper/Knot/releases/latest"><img src="https://img.shields.io/github/v/release/2b-zipper/Knot?sort=semver&style=flat&label=Release&color=2ea44f" alt="Release"></a>
  <a href="https://github.com/2b-zipper/Knot/releases"><img src="https://img.shields.io/github/downloads/2b-zipper/Knot/total?style=flat&label=Downloads&color=2ea44f" alt="Downloads"></a>
  <a href="https://github.com/2b-zipper/Knot/stargazers"><img src="https://img.shields.io/github/stars/2b-zipper/Knot?style=flat&label=Stars&color=2ea44f" alt="Stars"></a>
  <a href="https://github.com/2b-zipper/Knot/blob/main/LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-2ea44f?style=flat" alt="License"></a>
  <a href="https://crowdin.com/project/knot"><img src="https://img.shields.io/badge/Crowdin-Translate-2ea44f?style=flat" alt="Crowdin"></a>
</p>

![Banner](images/banner.png)

Knot is an Xposed module, currently in development, designed to improve the experience of using LINE on Android.

> [!IMPORTANT]
> ⚠️ This module is developed by individuals for educational purposes and is not affiliated with LY Corporation in any way. Using this module may violate LINE's Terms of Use, and the developers accept no responsibility for any disadvantage or damage resulting from its use, including account restrictions, suspension, or data loss. Use it at your own risk.

**Tested LINE versions**: 26.13.0, 26.13.1, 26.14.0, 26.15.0, 26.15.1, 26.16.0, 26.17.0, 26.17.1, 26.18.2, 26.19.0, 26.19.1, 26.19.2, 26.20.0
> Other versions should generally work, though some features may not.

**Supported languages**: 日本語, English, 繁體中文

## Screenshots

<p float="left">
  <img src="images/sc_settings.png" width="200" />
  <img src="images/sc_plusmenu.png" width="200" />
  <img src="images/sc_talk.png" width="200" />
</p>
<p float="left">
  <img src="images/sc_readhistory.png" width="200" />
  <img src="images/sc_unsend.png" width="200" />
  <img src="images/sc_customfont.png" width="200" />
</p>

## Features

Expand a category to see all features and descriptions. You can also browse the full list on [knot.2ipper.com](https://knot.2ipper.com/#all-features).

<details>
<summary><b>Privacy</b> (13)</summary>

| Feature | Description |
| --- | --- |
| Add "Read avoidance" to the plus menu | Lets you turn read avoidance on and off from the "+" menu at the top right of the Chats tab. When it is on, "Mark read after sending" and "Mark read after reacting" options appear as well. |
| Record read history | Records who read each message and when. Open it from the book icon at the top of the chat screen or the message long-press menu. |
| Add "Read up to here" to message long-press menu | Adds "Read up to here" to the long-press menu of unread messages so you can mark the chat as read up to the selected message. |
| Enable scroll preview | Re-enables the scroll preview feature that was removed from LINE Labs. Note: requires LINE 26.15.0 or later. |
| Use the classic chat list long-press menu | Shows only the menu, without the chat preview, when you long-press a chat in the chat list. Has no effect while "Enable scroll preview" is on. Note: requires LINE 26.15.0 or later. |
| Permanently hide chats | Keeps hidden chats hidden even when new messages arrive. When it is on, a toggle to temporarily show them is added to the "+" menu at the top right of the Chats tab. While they are shown, you can unhide a chat with "Unhide" in its long-press menu. |
| Keep unsent messages | Keeps messages on your device even after the sender unsends them. Unsent messages get an icon you can tap to see when they were withdrawn. |
| Extend the unsend time limit | During unsend only, reports the app version as 15.16.2, the last version with a 24-hour unsend limit, so the one-hour limit goes back to 24 hours. |
| Record message edit history | Saves the previous text whenever a message is edited and adds "Edit history" to the long-press menu of edited messages. |
| Show icon on scheduled messages | Shows a blue clock icon next to the timestamp of scheduled messages. Tap it to view when it was scheduled. |
| Show icon on mute messages | Shows a muted bell icon next to the timestamp of messages sent silently. |
| Show details on profiles | Adds an ⓘ icon to the top right of a friend's profile screen. Tapping it shows the MID and the dates the friend was added, favorited, and last updated their profile. Entries with no record show "—". |
| Prevent friend removal by Premium Block | Blocks others from hiding themselves from your friend list via Premium Block and notifies you when it happens. |

</details>

<details>
<summary><b>Chat</b> (12)</summary>

| Feature | Description |
| --- | --- |
| Enable mute messages | Re-enables the mute message feature that was removed from LINE Labs. |
| Improve photo send quality | Skips the automatic compression and resizing applied when sending photos, so they are sent at maximum quality — better than LINE's own "High quality" setting. |
| Allow videos longer than 5 minutes | Removes the 5-minute limit on video uploads so you can send longer videos. |
| Use the system camera | Uses your device's default camera app instead of the camera built into LINE. |
| Mute the in-app camera | Silences the shutter sound of LINE's built-in camera. Has no effect while the system camera is in use. |
| Search chats by member | Tap the magnifier icon inside the search box to pick a member and search only their messages. |
| Search chats from one character | Lowers the minimum in-chat search length from two characters to one. |
| Embed Search Keyword Assist in the search bar | Replaces the "Agent i Search Keyword Assist" row under the in-chat search bar with a button inside the search bar. Note: requires LINE 26.15.0 or later. |
| Use Search Keyword Assist with LYP Premium | Removes the Agent i+ subscription requirement added in LINE 26.18.2 for Search Keyword Assist so it can still be used with LYP Premium. |
| Show seconds on chat timestamps | Adds seconds to the time shown next to each message (for example 12:34 → 12:34:56). |
| Add a select-all button when deleting messages | Adds a button at the bottom of the message deletion screen that selects or deselects every message. |
| Open links in the default browser | Opens URLs in your system default browser instead of the in-app browser. |

</details>

<details>
<summary><b>Appearance</b> (15)</summary>

| Feature | Description |
| --- | --- |
| Hide ads | Hides the ads shown at the top of the chat list, on the Home screen, and elsewhere. |
| Hide Home recommendations and feed | Hides the recommended content and feed shown on the Home screen (including HOME26). |
| Hide the Home service list | Hides the service list shown on the Home screen. |
| Change the Home layout | Changes which Home tab variant is used. Setting it to "HOME" restores the classic Home screen. |
| Hide bottom tabs | Hides selected tabs from the bottom bar (News/Calls, Apps, Shopping, Wallet, OpenChat). |
| Hide OpenChat tab recommendations | Hides banners, trending lists, categories, live talks, and other non-chat sections in the OpenChat tab, keeping only your joined OpenChats. Note: only applies in regions with an OpenChat bottom tab. |
| Hide tab labels | Hides the text under the bottom tab icons. |
| Extend the tab tap area | Widens the touch target of the bottom tabs so they are easier to hit. |
| Hide header buttons | Hides selected buttons at the top right of the Chats tab (AI Friends, OpenChat, Calendar, Album (sub-devices)). |
| Hide Agent i buttons | Hides the "Agent i" button on every tab together with the "Show Agent i in chat rooms" toggle in the chat room "+" menu. |
| Hide Agent i in chat rooms permanently | Always hides the Agent i entry in the chat room message field. LINE normally only lets you hide it for 30 days; with this option it stays hidden regardless of that setting. |
| Enable a custom font | Applies any font file (.ttf / .otf) across the whole app. Restart the app for it to take effect. |
| Apply the AMOLED theme | Applies the AMOLED theme. You have to turn off "Apply the Black theme in dark mode". Menus and dialogs are matched to the AMOLED palette as well. |
| Keep the dark UI while a theme is applied | Keeps long-press menus and dialogs dark — they otherwise turn light when a theme is applied — regardless of the "Apply the Black theme in dark mode" setting. Not needed when "Apply the AMOLED theme" is on, which already covers it. |
| Show themes on sub-devices | Shows the "Themes" entry that LINE hides when you are signed in on a sub-device. Note: the theme shop cannot be opened; buy themes on your main device. |

</details>

<details>
<summary><b>Notifications & Calls</b> (14)</summary>

| Feature | Description |
| --- | --- |
| Reaction notifications | Notifies you about reactions to messages. Note: they are delivered when you open the app. If LINE is running as a foreground service, they arrive even while LINE is closed. |
| Reaction notification target | Sets which messages reaction notifications cover. "All messages" notifies for every message that gets a reaction; "My messages only" notifies only for the messages you sent. |
| Do not overwrite notifications | Groups up to seven messages in a single notification instead of replacing the previous one. |
| Show media previews in notifications | Preview images, video thumbnails, stickers, arranged stickers, and emoji in message notifications. |
| Hide the "Mute" notification button | Removes the "Mute" action button from LINE notifications. |
| Add a "Mark as read" notification button | Adds a button to message notifications that marks the chat as read and dismisses its notifications, the same as "Mark as read" in the chat list. The read receipt is sent even when read avoidance is on. |
| FCM Fix | Works around notifications not arriving on non-rooted devices (enabled by default on non-rooted devices). |
| FCM Fix Mode | Sets how FCM Fix works. "Legacy (keep Legy)" keeps LINE's own streaming connection alive to deliver notifications; "FIS (certificate spoof)" spoofs the signature as the official certificate when the FCM token is issued. |
| Re-register the FCM token | Requests a new FCM token for LINE when notifications are not arriving. |
| Always run LINE as a foreground service | Keeps LINE running in the background. May increase battery use. |
| Disable others' custom ringback tones | When you call someone, plays the default ringback tone instead of the song they set. |
| Use a custom ringtone | Plays any audio file as the ringtone for incoming LINE calls. |
| Silent call recording | Disables notifying the other party, onscreen recording indicators, and audio announcements when recording a call. Note: requires LINE 26.16.0 or later. |
| Disable incoming calls during a call | Automatically turns off LINE's "Allow voice calls" setting while you are on a call, and restores it when the call ends. If it was already off, it stays off. |

</details>

<details>
<summary><b>Backup</b> (3)</summary>

| Feature | Description |
| --- | --- |
| Back up chat history | Backs up your current chat history locally as a ZIP file to a chosen folder. |
| Restore chat history | Restores chat history from a local backup file (ZIP). Your current history is overwritten. |
| Google Drive backup & Google Sign-In (non-rooted devices) | Enables LINE's built-in Google Drive chat history backup/restore, Google Sign-In, and Google account linking on non-rooted devices (Morphe MicroG). Note: always enabled (no setting toggle). |

</details>

<details>
<summary><b>System</b> (3)</summary>

| Feature | Description |
| --- | --- |
| Spoof the official signature | Works around failures on patched builds of LINE, such as font downloads and biometric authentication. |
| Fix crashes after downgrading LINE | Prevents crashes after downgrading LINE to an older version. Some data that the newer version upgraded (such as caches) is deleted. Core data such as chat history is never touched. |
| Shake to open the debug menu | Shake the device to open a menu for checking logs and hook status. |

</details>

## Installation

<p>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22app.zipper.knot%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2F2b-zipper%2Fknot%22%2C%22author%22%3A%222b-zipper%22%2C%22name%22%3A%22Knot%22%2C%22overrideSource%22%3A%22GitHub%22%7D"><img src="images/badge_obtainium.png" height="75" alt="Get it on Obtainium"></a>
  &nbsp;&nbsp;
  <a href="https://github.com/2b-zipper/Knot/releases/latest"><img src="images/badge_github.png" height="75" alt="Get it on GitHub"></a>
</p>

### Rooted devices

1. Install an Xposed framework compatible with API 102, such as [Vector](https://github.com/JingMatrix/Vector/releases).
2. Install [Knot](https://github.com/2b-zipper/Knot/releases/latest) and enable the module in your manager.
3. Select LINE as the target app (module scope).
4. Restart LINE, then enable the features you want in Knot's module settings.
   * To open the module settings, long-press the settings button at the top right of the Home tab, or use the entry Knot adds to LINE's settings.

### Non-rooted devices
**!!! Be sure to back up your chat history before you start !!!**

#### 1. Preparation
1. Install the [forked version of NPatch](https://github.com/Nich87/NPatch).
2. Install [Morphe MicroG](https://github.com/MorpheApp/morphe-microg).
3. Open Morphe MicroG and tap `Ignore optimizations` to turn off battery optimization. Then open `Self-Check` and grant all the permissions listed there.
4. Open `Accounts` in Morphe MicroG and sign in with the Google account you used to back up your chat history.

#### 2. Patching and installing
5. Open NPatch, then grant it storage access and set the directory it will use.
6. Download and install the latest Knot from the release list on NPatch's home screen.
7. Tap the `Start Patch` button and choose a patching method.
   > `Download and Patch from Cloud Proxy` is recommended. If you download LINE yourself from APKMirror or a similar site, we recommend downloading and patching a version Knot has been tested on.
8. Select a LINE version or APK. On the `New Patch` screen, make sure `Force enable MicroG support` is turned on, then tap the `Start Patch` button at the bottom right to start patching.
9. When patching is done, tap the `Install` button at the bottom right to install it.
   > If Shizuku is installed, it is installed automatically.

#### 3. Initial setup and restoring your chat history
10. Launch LINE and log in. On the screen that asks you to choose a Google account for restoring your chat history, choose your account to restore it.
11. Tap the banner shown on LINE's Home screen to set the directory Knot will use, then long-press the settings button at the top right of Home to open Knot's module settings.
12. Enable the features you want in Knot's module settings.
    * To open the module settings, long-press the settings button at the top right of the Home tab, or use the entry Knot adds to LINE's settings.

## Release types

<table>
  <tr>
    <td><b>Release (stable)</b></td>
    <td>Thoroughly tested and confirmed to work reliably.<br><b>Use this version in most cases.</b></td>
  </tr>
  <tr>
    <td><b>RC (release candidate)</b></td>
    <td>A version for final checks before the official release.<br>More stable than Beta, but bugs may remain.</td>
  </tr>
  <tr>
    <td><b>Beta</b></td>
    <td>A version for testing new features and bug fixes.<br>It may contain unexpected bugs.</td>
  </tr>
</table>

## Developers

- [2b-zipper](https://github.com/2b-zipper)
- [Nich87](https://github.com/Nich87)

## License

This project is released under the [GNU GPLv3](LICENSE).

Under the GPLv3, you are free to copy, modify, and redistribute the code in this project. However, if you distribute code that uses or modifies it, you must **make the source code available and release it under the same GPLv3 license**. Distributing this code without making the source available, such as by reusing or reposting it without permission, is prohibited.
