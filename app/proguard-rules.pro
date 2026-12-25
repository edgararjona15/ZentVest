# ZenVest keeps no reflective domain model. WorkManager workers are instantiated by class name.
-keep class com.skilio.invierte.PriceAlertWorker { public <init>(...); }
-keep class com.skilio.invierte.DcaReminderWorker { public <init>(...); }
