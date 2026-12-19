export type Styles = {
  code: string;
  columns: string;
  group: string;
  plain: string;
};

export type ClassNames = keyof Styles;

declare const styles: Styles;

export default styles;
