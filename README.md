# Bookie Reader 📚

Bookie Reader is a modern, lightweight, and feature-rich Android e-book and audiobook reader built with Jetpack Compose. It supports a variety of formats including EPUB, PDF, MOBI, and AZW3, and offers a seamless reading and listening experience with both local and server-based library management.

## ✨ Features

- **Multi-format Support:** Seamlessly read EPUB, PDF, MOBI, and AZW3 files powered by Readium Kotlin Toolkit (with automatic non-linear cover page handling) and legacy fallbacks.
- **Audiobook Playback:**
  - Built-in audiobook player supporting chapter navigation, narrator metadata, customizable playback speed (`0.5x` to `2.0x`), and 15-second skip controls.
  - Persistent bottom **Mini Player** bar when backing out to the library.
  - System notification and lock-screen media controls (`MediaSession` + foreground playback service).
  - **Sleep Timer** with timed countdown or **End of Chapter** stop mode.
- **Server Sync, Offline Downloads & Progress Saving:**
  - Connect to your personal Bookie or Bookie-Plus server to sync reading and audiobook progress automatically, with encrypted local session storage.
  - Download books and audiobooks for offline reading/listening.
  - **Continue Reading** bar on the library screen that resumes at your exact saved location, with long-press progress reset.
  - **Local Import:** Add EPUB, PDF, MOBI, and AZW3 books directly from device storage.
- **Customizable Reading Experience:**
  - **In-Book Progress Scrubber** slider with live destination chapter title, page/position, and percentage preview.
  - **Foldable & Tablet Page Columns:** Switch EPUB layout between **Auto**, **Single**, and **Two-Page** spreads.
  - **In-Reader Brightness & Keep Screen On:** Dedicated reader brightness slider (with quick **System** reset) and Keep Screen On toggle.
  - Adjustable font sizes, themes (Light, Sepia, Dark, and System), Table of Contents drawer, and Bookmarks.
  - Flexible PDF scroll modes (Horizontal page-by-page swiping and Vertical continuous scroll).
- **Library Management:**
  - Instant search by title, author, series, tags, or file format (`epub`, `pdf`, `audiobook`, etc.).
  - Filter by **Downloaded**, **File Type**, **Reading Status** (In Progress / Unread / Completed), and **Tags**.
  - **Series Grouping** view with dedicated series cards, numeric reading-order drill-down, and standalone book section.
  - Sort by Title, Author, Series, Tag, or Type, plus uniform Grid and List view toggles.
- **Modern UI:** Built with Jetpack Compose and Material 3, scaling cleanly from folded phones to unfolded foldables, tablets, and desktop windows.

## 📸 Screenshots

<p align="center">
  <img width="840" height="355" alt="Dark and Light Mode — Grid expands up to any size" src="docs/screenshots/wide-grid.png" />
</p>

<p align="center">
  <img width="280" height="624" alt="Dark Mode" src="docs/screenshots/dark-mode.png" />
  <img width="280" height="624" alt="Light Mode" src="docs/screenshots/light-mode.png" />
  <img width="280" height="624" alt="Settings Screen" src="docs/screenshots/settings.png" />
</p>

<p align="center">
  <img width="280" height="624" alt="EPUB Reader Settings" src="docs/screenshots/epub-reader-settings.png" />
  <img width="280" height="624" alt="PDF Reader Settings" src="docs/screenshots/pdf-reader-settings.png" />
  <img width="280" height="624" alt="Table of Contents" src="docs/screenshots/toc.png" />
</p>

## 🛠 Tech Stack

- **Language:** [Kotlin](https://kotlinlang.org/)
- **UI Framework:** [Jetpack Compose](https://developer.android.com/jetpack/compose)
- **Dependency Injection:** Manual (Simplified for core logic)
- **Database:** [Room](https://developer.android.com/training/data-storage/room)
- **Networking:** [Retrofit](https://square.github.io/retrofit/) & [OkHttp](https://square.github.io/okhttp/)
- **Image Loading:** [Coil](https://coil-kt.github.io/coil/)
- **E-book Engines:** [Readium Kotlin Toolkit](https://readium.org/) & [EpubLib](https://github.com/psiegman/epublib)

## 🚀 Getting Started

1. **Prerequisites**: Ensure you have a running instance of [Bookie](https://github.com/sweatyeggs69/Bookie) or [Bookie-Plus](https://github.com/OmegaRa/Bookie-Plus).
2. **Connection**: Upon launching the app, enter your Bookie server URL and your credentials (username and password).
3. **Browsing**: Once connected, you'll see your library. You can pull to refresh the book list.
4. **Reading**: Tap a book to download and open it in the reader.

## 📄 License

This project is licensed under the MIT License - see the LICENSE file for details.

<a href="http://apps.obtainium.imranr.dev/redirect.html?r=obtainium://add/https://github.com/OmegaRa/Bookie-Reader/releases">
  <img src="https://github.com/user-attachments/assets/713d71c5-3dec-4ec4-a3f2-8d28d025a9c6" alt="Label" width="200" />
</a>
<a href="https://github.com/OmegaRa/Bookie-Reader/releases/tag/latest">
  <img src="https://github.com/machiav3lli/oandbackupx/raw/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" alt="Label" width="200" />
</a>
