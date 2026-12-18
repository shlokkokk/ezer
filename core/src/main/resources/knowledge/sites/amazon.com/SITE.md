---
name: amazon.com
display: Amazon
domains: ["amazon.com", "amazon.sg", "amazon.co.uk", "amazon.de", "amazon.co.jp"]
aliases: ["Amazon"]
apps: ["amazon"]
open: amazon.com
mode: desktop
description: Global shopping site: search products, check prices, variants and stock, and add to cart.
---
## What it is

A global shopping platform. Each country site (.com, .sg, .co.uk, .de, .co.jp) is a separate storefront with its own prices, stock, currency and shipping.

## Pages and URLs

- Search: open `/s?k=<keywords>` on the target country site, with the keywords URL-encoded.
- Product page: use the clean link keyed by ASIN. Cards on the search page may be rewritten into ad redirects.
- Without a specified region, the site lands on a country site based on the visitor's location.

## Features

- **Search**: public. Each result has an ASIN, title, price and currency, rating and review count; sponsored slots are marked.
- **Product page**: the buybox holds the main price, stock and seller terms; used and third-party offers are listed separately. For products with variants (color, size and so on), the initial price only applies to the default selection; picking another variant changes price and stock.
- **Add to cart**: the Add to Cart button on the product page; on success the page shows an "Added to Cart" notice.

## Known behavior

- Region redirects can leave the page without a price, or show currencies such as SGD or GBP.
- After adding to cart, the cart badge count and button color can update late.
- When the page layout changes or a bot check appears, product information cannot be read.
