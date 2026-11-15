(ns easy-cv.core.web-profiles-extra
  "Pure profile specs for civil engineer, investment banker, and aerospace.")

(def ^:private civil-person
  {:item/tags #{:structural :seismic :civil :infrastructure :pe}
   :person/name "Claire Vance, PE, M.ASCE"
   :person/email "claire.vance@structural-pe.example.org"
   :person/phone "+1 312 555 0174"
   :person/website "https://clairevance-pe.example.org"
   :person/location "Chicago, IL"
   :person/summary
   (str "Senior Structural Engineer (PE) specializing in high-rise "
        "lateral systems, seismic retrofits, and water infrastructure.")
   :person/links ["https://linkedin.com/in/clairevance-pe"]})

(def ^:private civil-orgs
  {:arup {:org/name "Arup" :org/type :company
          :org/location "Chicago, IL" :org/url "https://arup.com"}
   :tt   {:org/name "Thornton Tomasetti" :org/type :company
          :org/location "Chicago, IL"
          :org/url "https://thorntontomasetti.com"}
   :uiuc {:org/name "University of Illinois Urbana-Champaign"
          :org/type :school :org/location "Urbana, IL"
          :org/url "https://cee.illinois.edu"}
   :asce {:org/name "ASCE Structural Engineering Institute"
          :org/type :community :org/location "Reston, VA"
          :org/url "https://asce.org"}})

(def ^:private civil-history
  [{:org :arup :history/type :work
    :history/title "Senior Structural Engineer"
    :history/subtitle "Buildings & Seismic Practice"
    :history/start-date "2022-05" :history/location "Chicago, IL"
    :item/tags #{:structural :seismic :pe}
    :history/description "Engineer of record for tall buildings and seismic."
    :highlights
    ["Engineer of record for 30-story composite lateral core tower."
     "Directed seismic performance-based design across $480M portfolio."]}
   {:org :arup :history/type :work
    :history/title "Project Structural Engineer"
    :history/subtitle "Infrastructure & Water"
    :history/start-date "2019-04" :history/end-date "2022-04"
    :history/location "Chicago, IL"
    :item/tags #{:structural :infrastructure :seismic}
    :history/description "Designed seismic basins and treatment plants."
    :highlights
    ["Led nonlinear FE modeling for 120 MGD water plant basins."
     "Coordinated BIM/Revit clash resolution across 6 MEP trades."]}
   {:org :arup :history/type :work :history/title "Structural EIT"
    :history/subtitle "Structural Engineering"
    :history/start-date "2017-01" :history/end-date "2019-03"
    :history/location "Chicago, IL" :item/tags #{:structural :civil}
    :history/description "Wind and seismic load modeling in ETABS."
    :highlights
    ["Performed ASCE 7 wind and seismic load analysis in ETABS/SAP2000."
     "Completed 180+ steel connection checks and site inspections."]}
   {:org :tt :history/type :work :history/title "Junior Structural Designer"
    :history/subtitle "Bridge & Special Structures"
    :history/start-date "2015-06" :history/end-date "2016-12"
    :history/location "Chicago, IL" :item/tags #{:structural :civil}
    :history/description "Dynamic analysis for pedestrian truss bridges."
    :highlights
    ["Assisted dynamic modal analysis for long-span truss bridges."]}
   {:org :uiuc :history/type :education
    :history/title "B.S. in Civil Engineering"
    :history/subtitle "Structural Engineering Track"
    :history/start-date "2011-09" :history/end-date "2015-05"
    :history/location "Urbana, IL" :item/tags #{:civil :structural}
    :highlights
    ["James Scholar Honors; concrete canoe structural design lead."]}
   {:org :asce :history/type :volunteer
    :history/title "ASCE SEI Committee Member"
    :history/subtitle "Seismic Design & Performance Committee"
    :history/start-date "2020-02" :item/tags #{:seismic :structural}
    :highlights
    ["Co-authored practitioner guidance on ASCE 7-22 diaphragms."]}])

(def ^:private civil-skills
  {:etabs {:skill/name "ETABS" :skill/category "Analysis"
           :skill/level "Expert" :item/tags #{:structural :seismic}}
   :sap   {:skill/name "SAP2000" :skill/category "Analysis"
           :skill/level "Expert" :item/tags #{:structural :seismic}}
   :asce7 {:skill/name "ASCE 7" :skill/category "Standards"
           :skill/level "Expert" :item/tags #{:seismic :pe}}
   :revit {:skill/name "Revit" :skill/category "BIM"
           :skill/level "Advanced" :item/tags #{:structural :civil}}
   :seis  {:skill/name "Seismic Design" :skill/category "Engineering"
           :skill/level "Expert" :item/tags #{:seismic :pe}}
   :conc  {:skill/name "Reinforced Concrete" :skill/category "Materials"
           :skill/level "Advanced" :item/tags #{:civil :infrastructure}}})

(def ^:private civil-projects
  [{:project/name "30-Story Mixed-Use Tower"
    :project/description
    "Performance-based seismic and wind lateral core design in Chicago."
    :project/start-date "2022-06"
    :item/tags #{:structural :seismic :pe}
    :skills [:etabs :asce7 :seis]}
   {:project/name "Municipal Water Treatment Plant"
    :project/description
    "Seismic liquid-containing concrete basin design (120 MGD capacity)."
    :project/start-date "2020-01" :project/end-date "2022-03"
    :item/tags #{:structural :infrastructure :civil}
    :skills [:sap :conc :revit]}])

(def ^:private civil-docs
  [{:document/name "Professional Engineer (PE) License — Illinois"
    :document/type :diploma :document/date "2019-11"
    :document/venue "IDFPR" :document/citekey "vance2019pe"
    :item/tags #{:pe :structural :seismic}}
   {:document/name "Nonlinear Seismic Evaluation of Coupled Core Walls"
    :document/type :publication :document/date "2023-06"
    :document/venue "ASCE Journal of Structural Engineering"
    :document/citekey "vance2023asce"
    :document/authors ["C. Vance" "R. Morales"]
    :item/tags #{:seismic :structural}}])

(def ^:private civil-hobbies
  [{:hobby/name "Architectural Photography"
    :hobby/description "Documenting steel trusses and historic masonry."
    :item/tags #{:civil}}])

(def ^:private civil-configs
  [{:cv/id :civil-pe-full :cv/title "Structural Engineering Full CV (PE)"
    :cv/section-order [:work :projects :documents :education
                       :volunteer :skills :hobbies]
    :cv/style {:theme :swiss-grid :layout :single-column
               :font {:heading "Inter" :body "Inter"
                      :mono "IBM Plex Mono"}}
    :cv/rules {}}
   {:cv/id :civil-seismic :cv/title "Seismic & High-Rise Advisory CV"
    :cv/section-order [:work :projects :documents :skills :education]
    :cv/style {:theme :compact-ats :layout :two-column-sidebar
               :font {:heading "Inter" :body "Inter"
                      :mono "IBM Plex Mono"}}
    :cv/rules {:tags-any #{:seismic :structural :pe}
               :exclude-types #{:volunteer :hobbies}}}])

(def ^:private ib-person
  {:item/tags #{:ma :ib :corporate-finance :deals :valuation}
   :person/name "Julian Mercer, CFA"
   :person/email "julian.mercer@industrials-ib.example.org"
   :person/phone "+1 212 555 0163"
   :person/website "https://julianmercer.example.org"
   :person/location "New York, NY"
   :person/summary
   (str "Vice President in Industrials M&A advising corporate boards "
        "and sponsors on cross-border acquisitions and debt financings.")
   :person/links ["https://linkedin.com/in/julianmercer-cfa"]})

(def ^:private ib-orgs
  {:gs      {:org/name "Goldman Sachs" :org/type :company
             :org/location "New York, NY"
             :org/url "https://goldmansachs.com"}
   :wharton {:org/name "University of Pennsylvania, Wharton"
             :org/type :school :org/location "Philadelphia, PA"
             :org/url "https://wharton.upenn.edu"}
   :nyu     {:org/name "New York University, Stern" :org/type :school
             :org/location "New York, NY" :org/url "https://stern.nyu.edu"}
   :endow   {:org/name "University Endowment Mentorship"
             :org/type :community :org/location "New York, NY"
             :org/url "https://nyu.edu"}})

(def ^:private ib-history
  [{:org :gs :history/type :work
    :history/title "Vice President, Industrials M&A"
    :history/subtitle "Investment Banking Division"
    :history/start-date "2022-02" :history/location "New York, NY"
    :item/tags #{:ma :ib :corporate-finance :deals :valuation}
    :history/description "Execution lead for industrials M&A mandates."
    :highlights
    ["Led execution on $12B+ closed industrials and grid M&A deals."
     "Managed 10-person deal teams from pitch through signing."]}
   {:org :gs :history/type :work
    :history/title "Investment Banking Associate"
    :history/subtitle "Industrials Coverage"
    :history/start-date "2019-07" :history/end-date "2022-01"
    :history/location "New York, NY"
    :item/tags #{:ma :ib :corporate-finance :valuation}
    :history/description "LBO, DCF, and debt capital markets execution."
    :highlights
    ["Built LBO, DCF, and accretion models for Fortune 500 clients."
     "Executed $2.4B cross-border investment-grade debt offering."]}
   {:org :gs :history/type :work
    :history/title "Investment Banking Analyst"
    :history/subtitle "Mergers & Acquisitions"
    :history/start-date "2015-07" :history/end-date "2017-06"
    :history/location "New York, NY" :item/tags #{:ma :ib :valuation}
    :history/description "Valuation decks and sell-side diligence."
    :highlights
    ["Prepared board valuation decks and peer trading benchmarks."
     "Supported sell-side data rooms across 6 closed transactions."]}
   {:org :wharton :history/type :education
    :history/title "Master of Business Administration (MBA)"
    :history/subtitle "Finance & Corporate Strategy"
    :history/start-date "2017-09" :history/end-date "2019-05"
    :history/location "Philadelphia, PA" :item/tags #{:ib :corporate-finance}
    :highlights
    ["Palmer Scholar (top 5%); Co-President of Finance Club."]}
   {:org :nyu :history/type :education :history/title "B.S. in Finance"
    :history/subtitle "Stern School of Business"
    :history/start-date "2011-09" :history/end-date "2015-05"
    :history/location "New York, NY" :item/tags #{:ib :valuation}
    :highlights
    ["Magna Cum Laude; Undergraduate Investment Fund Portfolio Mgr."]}
   {:org :endow :history/type :volunteer
    :history/title "Alumni Investment Mentor"
    :history/subtitle "University Endowment Mentorship"
    :history/start-date "2020-09" :item/tags #{:ib :valuation}
    :highlights
    ["Mentor 6 undergraduate analysts yearly on valuation and ethics."]}])

(def ^:private ib-skills
  {:lbo  {:skill/name "LBO Modeling" :skill/category "Financial Modeling"
          :skill/level "Expert" :item/tags #{:ma :ib :valuation}}
   :dcf  {:skill/name "DCF Analysis" :skill/category "Valuation"
          :skill/level "Expert" :item/tags #{:valuation :corporate-finance}}
   :val  {:skill/name "Valuation" :skill/category "Advisory"
          :skill/level "Expert" :item/tags #{:valuation :ma}}
   :ma   {:skill/name "M&A Execution" :skill/category "Advisory"
          :skill/level "Expert" :item/tags #{:ma :deals}}
   :dcm  {:skill/name "Debt Capital Markets" :skill/category "Markets"
          :skill/level "Advanced" :item/tags #{:corporate-finance :deals}}
   :dd   {:skill/name "Financial Due Diligence" :skill/category "Advisory"
          :skill/level "Expert" :item/tags #{:ma :corporate-finance}}})

(def ^:private ib-projects
  [{:project/name "Project Titan $1.2B Buy-Side M&A"
    :project/description
    "Advised industrial automation acquirer on valuation and financing."
    :project/start-date "2023-03" :project/end-date "2023-11"
    :item/tags #{:ma :deals :valuation}
    :skills [:lbo :dcf :ma]}
   {:project/name "Nordic Grid $2.4B Debt Offering"
    :project/description
    "Structured multi-tranche senior notes for grid expansion."
    :project/start-date "2021-04" :project/end-date "2021-10"
    :item/tags #{:corporate-finance :deals}
    :skills [:dcm :val :dd]}])

(def ^:private ib-docs
  [{:document/name "CFA Charterholder" :document/type :diploma
    :document/date "2020-08" :document/venue "CFA Institute"
    :document/citekey "mercer2020cfa"
    :item/tags #{:valuation :corporate-finance}}
   {:document/name "FINRA Series 79 & Series 63 Licenses"
    :document/type :diploma :document/date "2015-09"
    :document/venue "FINRA" :document/citekey "mercer2015finra"
    :item/tags #{:ib :ma :corporate-finance}}])

(def ^:private ib-hobbies
  [{:hobby/name "Marathon Running"
    :hobby/description "Completed New York, Chicago, and Berlin marathons."
    :item/tags #{:ib}}])

(def ^:private ib-configs
  [{:cv/id :ib-dealmaker :cv/title "Industrials M&A Deal Sheet CV"
    :cv/section-order [:work :projects :education :documents
                       :skills :volunteer :hobbies]
    :cv/style {:theme :executive-serif :layout :single-column
               :font {:heading "Merriweather" :body "Source Sans 3"
                      :mono "JetBrains Mono"}}
    :cv/rules {}}
   {:cv/id :ib-corporate-finance
    :cv/title "Corporate Finance Advisory Bio"
    :cv/section-order [:work :projects :documents :skills :education]
    :cv/style {:theme :modern-minimal :layout :two-column-sidebar
               :font {:heading "Inter" :body "Inter"
                      :mono "IBM Plex Mono"}}
    :cv/rules {:tags-any #{:ma :corporate-finance :deals :valuation}
               :exclude-types #{:volunteer :hobbies}}}])

(def ^:private aero-person
  {:item/tags #{:aerospace :avionics :propulsion :flight-hw :ieee}
   :person/name "Dr. Maya Nair"
   :person/email "maya.nair@aerospace-gnc.example.org"
   :person/phone "+1 626 555 0185"
   :person/website "https://mayanair-aero.example.org"
   :person/location "Pasadena, CA"
   :person/summary
   (str "Principal Propulsion Architect designing radiation-hardened "
        "flight avionics, fault-tolerant GNC, and deep-space propulsion.")
   :person/links ["https://github.com/mnair-aero"
                  "https://ieeexplore.ieee.org/author/mnair"]})

(def ^:private aero-orgs
  {:jpl {:org/name "Jet Propulsion Laboratory" :org/type :lab
         :org/location "Pasadena, CA" :org/url "https://jpl.nasa.gov"}
   :cal {:org/name "California Institute of Technology" :org/type :school
         :org/location "Pasadena, CA" :org/url "https://caltech.edu"}
   :um  {:org/name "University of Michigan" :org/type :school
         :org/location "Ann Arbor, MI"
         :org/url "https://aero.engin.umich.edu"}
   :frc {:org/name "FIRST Robotics Competition" :org/type :community
         :org/location "Manchester, NH"
         :org/url "https://firstinspires.org"}})

(def ^:private aero-history
  [{:org :jpl :history/type :work
    :history/title "Principal Propulsion Architect"
    :history/subtitle "Flight Systems & Propulsion"
    :history/start-date "2022-08" :history/location "Pasadena, CA"
    :item/tags #{:aerospace :propulsion :flight-hw}
    :history/description "Architecture lead for deep-space propulsion GNC."
    :highlights
    ["Architected dual-string Hall-thruster power and GNC control loop."
     "Led Phase B/C critical design review for deep-space orbiter bus."]}
   {:org :jpl :history/type :work
    :history/title "Senior Flight Hardware Engineer"
    :history/subtitle "Avionics & Fault Protection"
    :history/start-date "2019-03" :history/end-date "2022-07"
    :history/location "Pasadena, CA"
    :item/tags #{:aerospace :avionics :flight-hw}
    :history/description "Radiation-hardened FPGA avionics and TVAC test."
    :highlights
    ["Delivered DO-178C DAL-A FPGA command decoder in VHDL."
     "Validated thermal-vacuum and radiation latch-up margins."]}
   {:org :jpl :history/type :work
    :history/title "Avionics Systems Engineer"
    :history/subtitle "Guidance & Control"
    :history/start-date "2016-07" :history/end-date "2019-02"
    :history/location "Pasadena, CA" :item/tags #{:aerospace :avionics}
    :history/description "6-DOF attitude control and flat-sat HIL testing."
    :highlights
    ["Built MATLAB/Simulink 6-DOF closed-loop attitude control models."
     "Executed hardware-in-the-loop flat-sat fault injection tests."]}
   {:org :cal :history/type :education
    :history/title "Ph.D. in Aerospace Engineering"
    :history/subtitle "GALCIT Propulsion & Control"
    :history/start-date "2011-09" :history/end-date "2016-06"
    :history/location "Pasadena, CA" :item/tags #{:aerospace :propulsion}
    :highlights
    ["Dissertation on fault-tolerant electric propulsion vectoring."]}
   {:org :um :history/type :education
    :history/title "B.S. in Aerospace Engineering"
    :history/subtitle "Flight Dynamics"
    :history/start-date "2007-09" :history/end-date "2011-05"
    :history/location "Ann Arbor, MI" :item/tags #{:aerospace :avionics}
    :highlights
    ["Summa Cum Laude; sounding-rocket avionics recovery lead."]}
   {:org :frc :history/type :volunteer
    :history/title "FIRST Robotics Judge"
    :history/subtitle "Southern California Regional"
    :history/start-date "2018-03" :item/tags #{:aerospace :avionics}
    :highlights
    ["Evaluated 30+ student teams on autonomous control engineering."]}])

(def ^:private aero-skills
  {:vhdl {:skill/name "VHDL" :skill/category "Hardware"
          :skill/level "Expert" :item/tags #{:avionics :flight-hw}}
   :do   {:skill/name "DO-178C" :skill/category "Standards"
          :skill/level "Expert" :item/tags #{:avionics :flight-hw}}
   :mat  {:skill/name "MATLAB" :skill/category "Simulation"
          :skill/level "Expert" :item/tags #{:aerospace :propulsion}}
   :fea  {:skill/name "FEA" :skill/category "Analysis"
          :skill/level "Advanced" :item/tags #{:aerospace :flight-hw}}
   :av   {:skill/name "Flight Avionics" :skill/category "Systems"
          :skill/level "Expert" :item/tags #{:avionics :ieee}}
   :prop {:skill/name "Electric Propulsion" :skill/category "Propulsion"
          :skill/level "Expert" :item/tags #{:propulsion :aerospace}}})

(def ^:private aero-projects
  [{:project/name "RadHard Flight Computer"
    :project/description
    "Triple-modular redundant VHDL avionics core for deep-space missions."
    :project/start-date "2020-02"
    :item/tags #{:avionics :flight-hw :ieee}
    :skills [:vhdl :do :av]}
   {:project/name "Hall-Thruster GNC Testbed"
    :project/description
    "6-DOF MATLAB and hardware-in-the-loop propulsion simulator."
    :project/start-date "2022-09"
    :item/tags #{:aerospace :propulsion}
    :skills [:mat :fea :prop]}])

(def ^:private aero-docs
  [{:document/name "Triple-Modular Redundant VHDL Avionics for Deep Space"
    :document/type :publication :document/date "2023-10"
    :document/venue "IEEE Aerospace Conference"
    :document/citekey "nair2023ieee"
    :document/authors ["M. Nair" "D. Cho"]
    :item/tags #{:aerospace :avionics :ieee}}
   {:document/name "US Patent 11,485,512 — Fault-Tolerant Valve Driver"
    :document/type :diploma :document/date "2022-11"
    :document/venue "USPTO" :document/citekey "nair2022patent"
    :item/tags #{:flight-hw :propulsion :aerospace}}
   {:document/name "Autonomous Fault Recovery in Cruise-Phase Avionics"
    :document/type :talk :document/date "2024-03"
    :document/venue "IEEE Aerospace Symposium"
    :document/citekey "nair2024talk"
    :item/tags #{:avionics :ieee}}])

(def ^:private aero-hobbies
  [{:hobby/name "Amateur Radio (Extra Class)"
    :hobby/description "Satellite telemetry tracking and balloon beacons."
    :item/tags #{:avionics}}])

(def ^:private aero-configs
  [{:cv/id :aero-flight-systems
    :cv/title "Aerospace Principal Architect CV"
    :cv/section-order [:work :projects :documents :education
                       :volunteer :skills :hobbies]
    :cv/style {:theme :compact-ats :layout :two-column-sidebar
               :font {:heading "Inter" :body "Inter"
                      :mono "IBM Plex Mono"}}
    :cv/rules {}}
   {:cv/id :aero-research-patents
    :cv/title "Avionics Publications & Patents"
    :cv/section-order [:documents :projects :work :education :skills]
    :cv/style {:theme :swiss-grid :layout :single-column
               :font {:heading "Merriweather" :body "Source Sans 3"
                      :mono "JetBrains Mono"}}
    :cv/rules {:tags-any #{:aerospace :avionics :ieee :flight-hw}
               :exclude-types #{:volunteer :hobbies}}}])

(def extra-profile-specs
  "Map of civil engineer, investment banker, and aerospace profile specs."
  {:civil-engineer
   {:person civil-person :orgs civil-orgs :history civil-history
    :skills civil-skills :projects civil-projects
    :documents civil-docs :hobbies civil-hobbies :configs civil-configs}
   :investment-banker
   {:person ib-person :orgs ib-orgs :history ib-history
    :skills ib-skills :projects ib-projects
    :documents ib-docs :hobbies ib-hobbies :configs ib-configs}
   :aerospace-engineer
   {:person aero-person :orgs aero-orgs :history aero-history
    :skills aero-skills :projects aero-projects
    :documents aero-docs :hobbies aero-hobbies :configs aero-configs}})
