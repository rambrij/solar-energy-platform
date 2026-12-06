# Marketplace navigation and sitemap

The marketplace header links directly to **Products**, **Solar Packages**, and **About**. Solar Technology and Mounting Structures are available together in the homepage resource section through **Read the Technology Guide** and **Mounting Structures**. Hover over **Products** or open its category toggle to pick a category. Use **Search products** on the catalogue page. Expand **Shop by category** to select a different category or use **Clear filters** to reset the catalogue filters. Solar Packages opens a separate page for the selected vendor. Signed-in customers can open **Cart** and **My Dashboard** from the homepage header, and use the workspace sidebar for their other account pages. Set your greeting in **Account → My Profile → Display name**. A blank name shows **Hi, Customer**.

Only one active vendor selected by the Platform Super Admin appears in public online shopping. Select or replace the seller from **Platform → Tenants → Set as online seller** on an ACTIVE tenant. The selection is persisted in audited platform configuration. Every other vendor remains available through its authenticated POS and tenant workspace. If no seller is selected, online shopping is unavailable.

The portal uses English. Public catalogue, product detail, and package prices are displayed in Indian rupees (INR).

| Destination | URL | Access |
| --- | --- | --- |
| Home | `/` | Public |
| Marketplace entry / selected storefront | `/` or `/shop` | Redirects to the selected active seller |
| Selected vendor storefront and catalogue | `/vendors/{selectedVendorSlug}/products` | Public, selected active vendor only |
| Catalogue and product search | `/vendors/{vendorSlug}/products` | Public, published products |
| Product detail | `/vendors/{vendorSlug}/products/{productId}` | Public, published product from the selected vendor |
| Solar Technology | `/solar-technology` | Public guide to panel types and quote comparisons |
| Mounting Guide | `/mounting-structures` | Public guide to rooftop and ground mounting |
| About | `/about` | Public introduction to the marketplace |
| Solar packages | `/vendors/{selectedVendorSlug}/solar-packages` | Public, published packages from the selected vendor |
| Quotation, site survey request, and general enquiry | `/request-quote` | Public, explicit consent |
| Dashboard | `/customer/dashboard` | Customer |
| Cart and checkout | `/customer/cart`, `/customer/reserved-cart` | Customer |
| Saved vendor carts | `/customer/saved-carts` | Customer |
| Orders and tracking | `/customer/purchases` | Customer |
| Quotations | `/customer/quotations` | Customer |
| Installations and warranties | `/customer/installations`, `/customer/warranties` | Customer |
| Warranty claims and engineer visits | `/customer/warranty-claims`, `/customer/service-visits` | Customer |
| Online returns and support | `/customer/returns`, `/customer/service-requests` | Customer |
| Profile settings | `/customer/profile` | Customer |

1. Open the marketplace; it redirects to the seller selected by the Platform Super Admin.
2. Use **Products** to browse the selected seller's catalogue or choose a published category. **Solar Packages** loads that seller's published bundles.
3. Choose **Request a quote or survey** to open the dedicated enquiry page, then select a request type. Signed-in customers can review their prefilled contact details. Give consent before submitting the enquiry.
4. The selected vendor receives the enquiry in its existing lead inbox and can arrange the survey or prepare a quotation. A site-survey enquiry is a request for follow-up.

## Local demo product photos

With the local profile and the standard Docker Compose object storage, Saumya Solar Rooftops (tenant `910001`) starts with the following photo-backed products. Open **Products**, search by SKU, and choose **View details** to see the matching photo. The catalogue shows the same cover image.

| SKU | Demo product |
| --- | --- |
| `SS-PANEL-580-TOPCON` | 580 W N-type TOPCon solar panel |
| `SS-GROWATT-INV-5K` | Growatt 5 kW grid-tied inverter |
| `SS-CABLE-4SQMM-100M` | 4 mm² solar DC cable, 100 m roll |
| `SS-DCDB-ACDB-BOARD` | Solar AC/DC distribution board |
| `SS-MC4-PAIR` | MC4-compatible connector pair |
| `SS-ROOF-MOUNTING-STRUCTURE` | Fixed-tilt rooftop mounting structure |
| `SS-SOLAR-COMBINER-BOX` | PV DC string combiner box |

Each product starts with 100 available units at the designated stock location on a clean local database. The opening receipts are applied once, so restarting preserves later sales and stock movements. Prices and tax rates are illustrative demo values. When running the backend outside Compose, configure its existing object-storage endpoint and credentials to import the photos. If storage was temporarily unavailable, restore it and restart the backend.
