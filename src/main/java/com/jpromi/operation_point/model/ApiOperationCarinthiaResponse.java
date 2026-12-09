package com.jpromi.operation_point.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class ApiOperationCarinthiaResponse {
    private Map<String, List<Alert>> alerts;
    private Config config;

    @Data
    public static class Alert {
        private String id;
        private String date;
        private Long ts;
        private String type;
        private Icon icon;
        private String department;
        private Long sorting;
        private String org;
        private String district;
        private Boolean ended;
        private List<String> location;

        @Data
        public static class Icon {
            private String icon;
        }
    }

    @Data
    public static class Config {
        private PublicAlertOverview publicAlertOverview;

        @Data
        public static class PublicAlertOverview {
            private List<List<Double>> homeBounds;
            private Filtering filtering;
            private Boolean prependOrgnameToDepartment;
            private List<TileLayer> tileLayers;

            @Data
            public static class Filtering {
                private List<TimeRange> timeRanges;
                private List<String> organizations;

                @Data
                public static class TimeRange {
                    private String name;
                    private Long value;
                }
            }

            @Data
            public static class TileLayer {
                private String name;
                private String url;
                private Options options;
                private String type;

                @Data
                public static class Options {
                    private String shortCode;

                    @JsonProperty("HTTPS")
                    private Boolean https;
                    private String attribution;
                    private List<List<Double>> bounds;
                }
            }
        }
    }
}
