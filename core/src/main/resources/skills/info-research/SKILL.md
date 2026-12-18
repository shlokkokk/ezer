---
name: info-research
display: Research a topic
description: Get to the bottom of something online: find leads, read original sources, cross-check, and give sources and dates
aliases: ["research", "look into", "help me understand"]
apps: ["reddit", "youtube", "x", "tiktok"]
sites: ["youtube.com", "github.com"]
terms: ["research", "look up", "learn about", "background", "compare", "is it legit", "source", "latest"]
---
## Entry point

First pin down what to research: full name, region, time period, version or model. If names clash or the wording is ambiguous, ask the user once, and meanwhile research the parts the question does not affect. For conditions the user did not give (such as a time range), pick a common set yourself and state which one at the start of the conclusion.

Start with `web_navigate` to open a search page (Google, Bing, DuckDuckGo), or use the in-app search of a relevant app.

## Steps

1. **Find leads**: do two or three broader searches first to see what is being said, which sites cover it, and whether there is an authoritative publisher. For in-site search use two to four keywords, not a full question.
2. **Find the original source**: trace the fact the user asked about to where it was first published: the publisher's own site, official announcements, original documents, the paper itself, the product or service's own page. Treat news and reposts as leads only, and follow their links or names to the original.
3. **Add experience and the other side**: for real-world experience check communities and video platforms (Reddit, YouTube, X, TikTok, forums), and for problems check complaint and review sites. Run one search specifically for negative words ("problems", "complaints", "downsides").
4. **Cross-check**: read each key conclusion in at least two unrelated sources. When they disagree, look at publication dates and which side is closer to the facts, and write down the disagreement itself.
5. **Write the conclusion**: after each conclusion give the source (site or publisher) and the date of that content; keep what the source says separate from your own inferences; for things you looked for but did not find, say where you looked and what is still missing.

## Common pitfalls

- Search result snippets are not the original text and are often truncated or stale; open the page with `web_read_page` to read the body, and note which site you actually landed on.
- One press release gets reposted by many sites; it looks like many sources but is really one.
- Promotional posts, reviews with purchase links and anonymous leaks are less reliable; flag them when you use them.
- A date on the page may be the repost or update date, not when the event happened.
- Finding nothing, a page that will not open, or a sign-in wall only means you did not read it this time; it does not mean "this never happened".

## What counts as done (evidence)

Every conclusion points back to a page actually read this time, with its source and date; key conclusions have two independent sources; weak or contradictory points are explained.

## When to stop and hand over to the user

Hand the findings to the user when the content needs sign-in to view, or when the next step becomes booking, buying or signing up, which the user must decide or pay for.
