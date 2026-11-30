# Marketplace navigation and sitemap

The marketplace header links directly to **Products**, **Solar Packages**, **Solar Technology**, and **Mounting Guide**. Hover over **Products** or open its category toggle to pick a category. Use **Search products** on the catalogue page. Expand **Shop by category** to select a different category or use **Clear filters** to reset the catalogue filters. Solar Packages opens a separate page for the selected vendor. Customers use the left sidebar to access their account and open **My Single-Vendor Cart**. Set your greeting in **Account → My Profile → Display name**. A blank name shows **Hi, Customer**.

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
| Contact Us | `/contact` | Public enquiry form for the selected seller |
| Solar packages | `/shop/solar-packages` | Public, published packages from the selected vendor |
| Quotation, site survey request, and general enquiry | `/vendors/{selectedVendorSlug}/products#vendor-enquiry` | Public, explicit consent |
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
3. Choose **Request a quote or survey** and select a request type. Signed-in customers can review their prefilled contact details. Give consent before submitting the enquiry.
4. The selected vendor receives the enquiry in its existing lead inbox and can arrange the survey or prepare a quotation. A site-survey enquiry is a request for follow-up.
