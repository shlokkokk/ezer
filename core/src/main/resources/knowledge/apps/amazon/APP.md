---
name: amazon
display: Amazon
packages: ["com.amazon.mShop.android.shopping"]
aliases: ["Amazon", "amazon"]
sites: ["amazon.com"]
open: Amazon
description: Global online shopping: product search, price comparison, cart and order tracking
---
## What it is
Amazon is a global shopping app, package `com.amazon.mShop.android.shopping`. For web knowledge see `amazon.com`. It supports searching products, checking out and tracking deliveries across country storefronts.

## Layout
The bottom navigation has four tabs: Home, You (account), Cart, and Menu (three lines).
- **Home**: a full-width search bar at the top with camera scan (barcodes or objects) and microphone icons; a "Deliver to..." address pill sits below it; the body shows deals, recommendations based on browsing history and category browsing.
- **Search results**: Filters at the top (brand, Prime, price range, rating, seller) and sorting (Featured, Price low to high, Avg. customer review); promoted cards marked "Sponsored" are mixed into the results.
- **Product page**: an image carousel at the top, then the full product name, rating count, price and discount, then the variant picker (size, color, capacity), Ships from / Sold by, a yellow "Add to Cart" button and an orange "Buy Now" button.
- **You page**: "Your Orders", "Buy Again", "Your Account" and "Your Lists" at the top.

## Features
- **Searching past ads**:
  - Type the full product name or model in the search bar. In the results, prefer organic listings and watch for slots marked with a small "Sponsored".
- **Adding to cart and comparing safely**:
  - After opening a product, first confirm the right color or size variant is selected and check stock status (In Stock / Only X left).
  - For comparison tasks, prefer the yellow "Add to Cart"; **never tap the orange "Buy Now" lightly**, since it can trigger a one-tap order charged to the default card.
- **Order tracking**:
  - Open the You tab and tap "Your Orders" to see recent order details and live delivery progress (Track Package).

## Known behavior
- **Country storefronts change what is on the shelf**: Amazon's country sites are separate. If the currency or stock looks wrong, check Country & Language in the menu; each country has its own delivery addresses and fees.
- **One-tap purchase trap**: with 1-Click enabled, tapping "Buy Now" pays and places the order directly, so be very careful during automated tasks.
- **Membership pop-ups**: Prime subscription or free trial offers often pop up while browsing or checking out; decline with "No, thanks".
