# Detector model (not bundled)

Put two files here to enable unit detection:

- `yolov8n_cr.tflite`: a YOLOv8-nano model you train on labelled arena crops (the `arena`
  ROI from `layout.json`), exported with `yolo export model=best.pt format=tflite imgsz=640`
  (no NMS in the graph; float32, or int8 with quantisation params).
- `labels.txt`: one class per line, in training order. Class names must be card ids from
  `decks.json` (for example `hog_rider`). Add the suffix `_enemy` / `_ally` to train team-aware
  classes; without it the team comes from health-bar colour, then from the river side.

Without these files the app still runs: elixir, hand and OCR work, the engine just sees no units.
