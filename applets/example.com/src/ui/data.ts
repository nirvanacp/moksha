import { createContext, useContext } from "react";
import type { AppData } from "../data";

export const DataContext = createContext<AppData | null>(null);

/** The data layer, for screens. */
export function useData(): AppData {
  const data = useContext(DataContext);
  if (!data) throw new Error("useData needs the app's DataContext");
  return data;
}
