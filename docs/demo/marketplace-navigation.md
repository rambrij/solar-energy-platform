# Marketplace navigation and sitemap

The marketplace header keeps vendor discovery, product search, solar packages, and the enquiry action available without sign-in. On narrow screens, open **Menu** to reach the expandable groups. **Vendors** and the enquiry action stay visible. Customer sessions also show **My Account**, **Cart**, and **Sign out**.

Only the active vendor selected for online sales appears in the online marketplace. The local demo starts with Saumya Solar Rooftops. A Platform Super Admin can change the selection from **Platform → Tenants → Set as online seller** on an active tenant. The previous seller continues through its authenticated POS workspace.

The portal uses English. Public catalogue, product detail, and package prices are displayed in Indian rupees (INR).

| Destination | URL | Access |
| --- | --- | --- |
| Home | `/` | Public |
| Vendor directory and vendor search | `/vendors#vendor-directory` | Public |
| Vendor storefront | `/vendors/{vendorSlug}` | Public, active vendor |
| Catalogue and product search | `/vendors/{vendorSlug}/products` | Public, published products |
| Product detail | `/vendors/{vendorSlug}/products/{productId}` | Public, published product from the selected vendor |
| Solar packages | `/vendors/{vendorSlug}#solar-packages` | Public, published packages from the selected vendor |
| Quotation, site survey request, and general enquiry | `/vendors/{vendorSlug}#vendor-enquiry` | Public, explicit consent |
| Dashboard | `/customer/dashboard` | Customer |
| Cart and checkout | `/customer/cart`, `/customer/reserved-cart` | Customer |
| Saved vendor carts | `/customer/saved-carts` | Customer |
| Orders and tracking | `/customer/purchases` | Customer |
| Quotations | `/customer/quotations` | Customer |
| Installations and warranties | `/customer/installations`, `/customer/warranties` | Customer |
| Warranty claims and engineer visits | `/customer/warranty-claims`, `/customer/service-visits` | Customer |
| Online returns and support | `/customer/returns`, `/customer/service-requests` | Customer |
| Profile settings | `/customer/profile` | Customer |

1. Open the directory and select an active vendor.
2. Use **Products** to open the catalogue or select one of the vendor's published categories. **Solar Packages** loads that vendor's published bundles.
3. Choose **Request a quote or survey** and select a request type. Signed-in customers can review their prefilled contact details. Give consent before submitting the enquiry.
4. The selected vendor receives the enquiry in its existing lead inbox and can arrange the survey or prepare a quotation. A site-survey enquiry is a request for follow-up.
