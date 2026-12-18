---
name: uber-eats
display: Uber Eats
packages: ["com.ubercab.eats"]
aliases: ["Uber Eats", "UberEats", "uber eats", "ubereats"]
sites: []
open: Uber Eats
description: Food delivery: restaurants, menus and orders
---
## What it is
Uber Eats is a food delivery app, package `com.ubercab.eats`.

## Layout
It has Home/search, restaurant menus, Cart and Orders. Restaurant delivery is a separate channel from Grocery, Convenience, Retail and so on.

## Features
- **Restaurants**: shown for the delivery address, with name, rating, reviews, estimated delivery time, delivery fee, promotions, open status and link, and both Delivery and Pickup modes. Closed restaurants show no estimated delivery time.
- **Menus**: dish names, categories, prices in the local currency, options, and whether sold out. Usually viewable without signing in.
- **Cart**: shows options, quantities, the minimum order, each fee, the address and unit details, and the total. Each tap on Add adds one item.
- **Orders**: Orders holds past orders and the delivery progress of current ones.

## Known behavior
- Restaurants and grocery or retail items are in different channels.
- Sign-in or verification prompts may appear.
