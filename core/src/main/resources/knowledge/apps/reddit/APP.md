---
name: reddit
display: Reddit
packages: ["com.reddit.frontpage"]
aliases: ["Reddit", "reddit"]
open: Reddit
description: Community forums: subreddits, posting, voting, comment replies and messages
---
## What it is
Reddit is a global community forum and content aggregation app, package `com.reddit.frontpage`. Content is organized into subreddits (prefixed `r/`), and users build community reputation (karma) by posting, voting, commenting and following.

## Layout
The bottom navigation has five tabs: Home, Communities, + (create post), Chat and Inbox.
- **Home**: the top left switches between Home (followed), Popular and Watch (video); search and the avatar are on the right. Post cards show the subreddit (`r/...`), poster, time, title, body or image/video, Upvote/Downvote buttons, comment count and Share.
- **Communities**: recently visited, joined communities and Custom Feeds. A subreddit page has a banner, description, member count and a "Join" button at the top.
- **Post page**: tapping a card shows the full post or full-width media, a sort switch (Best, Top, New, Controversial), and a nested comment tree below. Each comment has a collapse line on the left and Upvote/Downvote, Reply and Share below.
- **Post editor**: opened with "+" in the bottom bar. The community picker "Select a community" is at the top, then post types (Text, Images, Video, Link, Poll), the title and body fields, "Add tags and flair" plus NSFW and Spoiler toggles, and the "Next / Post" button at the top right.

## Features
- **Browsing and voting**:
  - Posts and comments have up and down arrows: Upvote turns orange, Downvote turns purple, and tapping a lit arrow again removes the vote.
- **Creating a post**:
  - Tap "+" in the bottom bar and search for and pick the target community in "Select a community".
  - Enter the required Title; then type the body, add images or paste a link for the chosen type.
  - **Required flair**: many communities require flair. If "Next" or "Post" at the top right is greyed out, tap "Add tags and flair", pick one from the sheet (such as Discussion or News) and tap "Apply"; the button then lights up.
  - Tap "Post" at the top right to publish.
- **Commenting and replying**:
  - **Commenting on a post**: type in the "Add a comment" box fixed at the bottom of the post page and tap the blue arrow to send.
  - **Replying to a comment**: tap "Reply" under that comment, write in the reply box and send; it nests under that comment.
  - **Collapsing comment trees**: tap the comment body or long-press to collapse it and all its replies into one line, to skim to the next top-level comment.
- **How karma is earned**:
  - Reddit karma is split into Post Karma and Comment Karma.
  - New accounts earn karma most easily in large, low-barrier communities (such as `r/AskReddit`, `r/casualiama`, `r/aww`): write constructive, relatable comments on active threads (sorted by Rising or Hot) to earn upvotes, or share good content in communities that allow new users.
- **Search scope**:
  - Search on Home searches the whole site; inside a subreddit the search bar shows the `r/name` prefix and only searches that community's posts and comments.

## Known behavior
- **Leftover state**: if it was closed on a post or deep in comments, it reopens there. Tap "←" at the top left to go back to the subreddit or Home.
- **NSFW and spoiler blur**: sensitive or spoiler content is blurred by default and the card shows "18+" or "Spoiler"; tap "Yes / View" in the middle to unblur.
- **Account age and karma thresholds**: strict communities (some trading, question or tech subreddits) filter by account age or minimum karma. Posts that fall short are removed automatically by AutoModerator, which explains why in an Inbox message.
- **Rating and notification prompts**: in-app cards such as "Rate Reddit" and "Turn on notifications" appear often; close them with "Not now" or "No thanks".
