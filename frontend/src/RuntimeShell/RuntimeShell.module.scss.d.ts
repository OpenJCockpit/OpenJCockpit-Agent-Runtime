export type Styles = {
  back: string;
  content: string;
  skeleton: string;
  tabs: string;
  visuallyHidden: string;
};

export type ClassNames = keyof Styles;

declare const styles: Styles;

export default styles;
