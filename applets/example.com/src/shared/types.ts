/** The page module's feed names, shared by the page module and the data layer. */
export const FEEDS = { links: "links" } as const;

/** One link on the website's current page. Replace it with the records your applet needs. */
export interface Link {
  text: string;
  url: string;
  /** Text of the list item or paragraph around the link. */
  around: string;
}
